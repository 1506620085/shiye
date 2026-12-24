package cn.shiye.backup;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.*;
import java.time.temporal.WeekFields;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import static java.nio.file.StandardOpenOption.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class ArchiveStore implements AutoCloseable {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String MARKER=".shiye-archive-v1";
    private static final String DUMP="database.dump";
    private static final String MANIFEST="manifest.json";
    private static final String SEAL="manifest.sha256";
    private final Path batches,pool,work;
    private final FileChannel channel;
    private final FileLock lock;

    public record Content(long bytes,String sha256) {
        void check() throws IOException {
            if(bytes<=0||sha256==null||!sha256.matches("[0-9a-f]{64}"))throw new IOException("INVALID_DIGEST");
        }
    }
    public record Manifest(int format,UUID id,long created,String version,Content database,Content jar,
                           Snapshot snapshot,long copiedBytes) {}
    public record Batch(UUID id,long created,String schema,String version,boolean jar,boolean pinned,
                        int files,long bytes,long copiedBytes) {}
    @FunctionalInterface interface Progress {
        void update(String phase,int processed,int total,long copied);
    }

    static void init(Path root) throws IOException {
        if(!root.isAbsolute())throw new IOException("ABSOLUTE_PATH_REQUIRED");
        Files.createDirectory(root);
        for(String dir:List.of("batches","objects","work"))Files.createDirectory(root.resolve(dir));
        Files.writeString(root.resolve(MARKER),"SHIYE-1",CREATE_NEW);
    }
    private static Path directory(Path path) throws IOException {
        if(!Files.isDirectory(path,NOFOLLOW_LINKS))throw new IOException("INVALID_DIRECTORY");
        return path;
    }
    private static Path file(Path path) throws IOException {
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS))throw new NoSuchFileException(path.toString());
        return path;
    }
    static ArchiveStore forJob(Path root) throws IOException,InterruptedException {
        // 定时任务可能遇到面板正在短暂读取清单。有限等待，避免和离线恢复长时间互相阻塞。
        for(int attempt=0;;attempt++){
            try{return new ArchiveStore(root);}
            catch(OverlappingFileLockException busy){
                if(attempt>=40)throw new IOException("ARCHIVE_BUSY",busy);
                Thread.sleep(250);
            }
        }
    }
    ArchiveStore(Path root) throws IOException {
        directory(root);
        if(!root.isAbsolute()||!Files.readString(file(root.resolve(MARKER))).equals("SHIYE-1"))
            throw new IOException("NOT_INITIALIZED");
        batches=directory(root.resolve("batches"));
        pool=directory(root.resolve("objects"));
        work=directory(root.resolve("work"));
        channel=FileChannel.open(root.resolve(".lock"),CREATE,WRITE,NOFOLLOW_LINKS);
        try {
            lock=channel.tryLock();
            if(lock==null)throw new IOException("ARCHIVE_BUSY");
        }catch(IOException|RuntimeException e){channel.close();throw e;}
    }
    @Override public void close() throws IOException {
        try{lock.release();}finally{channel.close();}
    }

    static Content digest(InputStream in) throws IOException {
        var hash=Snapshot.digest();
        long length=0;
        byte[] buf=new byte[256*1024];
        int n;
        while((n=in.read(buf))!=-1){
            hash.update(buf,0,n);
            length+=n;
        }
        return new Content(length,HexFormat.of().formatHex(hash.digest()));
    }
    static Content digest(Path p) throws IOException {
        try(var in=Files.newInputStream(file(p))){return digest(in);}
    }
    static void check(Path path,Content expected) throws IOException {
        expected.check();
        if(Files.size(file(path))!=expected.bytes()||!digest(path).equals(expected))
            throw new IntegrityException();
    }
    static final class IntegrityException extends IOException {}
    static final class InsufficientSpaceException extends IOException {}

    static void requireSpace(long available,long required) throws InsufficientSpaceException {
        if(available<required)throw new InsufficientSpaceException();
    }
    Path dump(UUID id) throws IOException {return file(directory(batches.resolve(id.toString())).resolve(DUMP));}
    Path object(Content content) throws IOException {
        content.check();
        String key=content.sha256();
        return file(directory(pool.resolve(key.substring(0,2))).resolve(key));
    }
    static Content content(Snapshot.Original o){return new Content(o.bytes(),o.sha256());}

    private long save(Content expected,Input source) throws IOException {
        expected.check();
        String key=expected.sha256();
        Path sub=pool.resolve(key.substring(0,2));
        if(!Files.exists(sub,NOFOLLOW_LINKS))Files.createDirectory(sub);
        Path dest=directory(sub).resolve(key);
        if(Files.exists(dest,NOFOLLOW_LINKS)){
            check(dest,expected);
            return 0;
        }
        Path temp=work.resolve(UUID.randomUUID()+".blob");
        requireSpace(Files.getFileStore(work).getUsableSpace(),expected.bytes());
        try{
            try(var input=source.open()){
                Files.copy(input,temp);
            }
            check(temp,expected);
            Files.move(temp,dest,StandardCopyOption.ATOMIC_MOVE);
            return expected.bytes();
        }finally{Files.deleteIfExists(temp);}
    }
    private interface Input{InputStream open() throws IOException;}

    Manifest backup(UUID id,Postgres source,Postgres scratch,S3Client storage,String bucket,
                    String jarPath,Progress progress) throws Exception {
        Path stage=Files.createDirectory(work.resolve(id.toString()));
        try {
            long created=System.currentTimeMillis();
            Path database=stage.resolve(DUMP);
            progress.update("归档 PostgreSQL",0,0,0);
            source.dump(database);
            Content dump=digest(database);
            dump.check();
            progress.update("隔离还原并生成清单",0,0,0);
            String temp=scratch.create("shiye_scratch_");
            Snapshot snapshot;
            try {
                scratch.restore(temp,database);
                try(var connection=scratch.open(temp)){snapshot=Snapshot.read(connection);}
            } finally {scratch.dropScratch(temp);}

            Content jar=null;
            long copied=0;
            var seen=new HashSet<Content>();
            if(!jarPath.isBlank()){
                Path path=Path.of(jarPath);
                jar=digest(path);
                copied+=save(jar,()->Files.newInputStream(path));
                seen.add(jar);
            }
            int n=0,total=snapshot.originals().size();
            for(var original:snapshot.originals()){
                progress.update("增量归档原件",n++,total,copied);
                if(!seen.add(content(original)))continue;
                var request=GetObjectRequest.builder().bucket(bucket).key(original.key()).build();
                copied+=save(content(original),()->storage.getObject(request));
            }
            var manifest=new Manifest(1,id,created,Objects.toString(ArchiveStore.class.getPackage()
                    .getImplementationVersion(),"development"),dump,jar,snapshot,copied);
            Path list=stage.resolve(MANIFEST);
            Files.write(list,JSON.writeValueAsBytes(manifest),CREATE_NEW);
            Files.writeString(stage.resolve(SEAL),digest(list).sha256(),CREATE_NEW);
            progress.update("复核归档",total,total,copied);
            check(database,dump);
            if(!manifest.equals(read(stage,id)))throw new IOException("MANIFEST_MISMATCH");
            progress.update("提交批次",total,total,copied);
            Files.move(stage,batches.resolve(id.toString()),StandardCopyOption.ATOMIC_MOVE);
            return manifest;
        } finally {
            if(Files.isDirectory(stage,NOFOLLOW_LINKS))removeBatch(stage);
        }
    }
    private Manifest read(Path dir,UUID id) throws IOException {
        Path list=file(directory(dir).resolve(MANIFEST));
        if(!digest(list).sha256().equals(Files.readString(file(dir.resolve(SEAL))).trim()))
            throw new IntegrityException();
        var m=JSON.readValue(Files.readAllBytes(list),Manifest.class);
        if(m.format()!=1||!id.equals(m.id())||m.created()<=0||m.snapshot()==null)
            throw new IOException("BAD_MANIFEST");
        m.database().check();
        if(m.jar()!=null)m.jar().check();
        for(var o:m.snapshot().originals())o.validate();
        return m;
    }
    Manifest read(UUID id) throws IOException {return read(batches.resolve(id.toString()),id);}
    boolean pinned(UUID id){return Files.isRegularFile(batches.resolve(id.toString()).resolve("PIN"),NOFOLLOW_LINKS);}
    void pin(UUID id,boolean value) throws IOException {
        read(id);
        Path marker=batches.resolve(id.toString()).resolve("PIN");
        if(value&&!pinned(id))Files.writeString(marker,id.toString(),CREATE_NEW);
        if(!value&&pinned(id))Files.delete(marker);
    }
    // 每次只展开一个清单。长期留存的批次共用对象池，不应同时在内存中展开所有原件。
    List<Batch> list() throws IOException {
        List<Batch> result=new ArrayList<>();
        try(var entries=Files.newDirectoryStream(batches)){
            for(var path:entries){
                var name=path.getFileName().toString();
                UUID id=UUID.fromString(name);
                if(!id.toString().equals(name))throw new IOException("UNKNOWN_BATCH");
                var m=read(id);
                var originals=m.snapshot().originals();
                result.add(new Batch(id,m.created(),m.snapshot().schema(),m.version(),m.jar()!=null,pinned(id),
                        originals.size(),originals.stream().mapToLong(Snapshot.Original::bytes).sum(),m.copiedBytes()));
            }
        }
        result.sort(Comparator.comparingLong(Batch::created).reversed());
        return result;
    }

    Manifest verify(UUID id,Progress progress) throws IOException {
        var m=read(id);
        verify(m,new HashSet<>(),progress);
        return m;
    }
    private void verify(Manifest m,Set<Content> seen,Progress progress)throws IOException {
        int count=m.snapshot().originals().size(),n=0;
        progress.update("核对数据库归档",0,count,0);
        check(dump(m.id()),m.database());
        if(m.jar()!=null&&seen.add(m.jar()))check(object(m.jar()),m.jar());
        for(var o:m.snapshot().originals()){
            if(seen.add(content(o)))check(object(content(o)),content(o));
            progress.update("核对备份原件",++n,count,0);
        }
    }
    private static void removeBatch(Path dir) throws IOException {
        directory(dir);
        for(String name:List.of(SEAL,MANIFEST,DUMP))Files.deleteIfExists(dir.resolve(name));
        Files.delete(dir);
    }

    // 按当地自然日与 ISO 周各保留最新一份，取并集。先核对所有保留副本，再释放无引用的数据。
    int prune(int days,int weeks,ZoneId zone) throws IOException {
        if(days<1||weeks<1)throw new IllegalArgumentException("RETENTION");
        var daily=new HashSet<LocalDate>();
        var weekly=new HashSet<String>();
        var verified=new HashSet<Content>();
        var expired=new ArrayList<UUID>();
        var batchesByDate=list();
        if(batchesByDate.isEmpty())return 0;
        for(var m:batchesByDate){
            var day=Instant.ofEpochMilli(m.created()).atZone(zone).toLocalDate();
            String week=day.get(WeekFields.ISO.weekBasedYear())+"-"+day.get(WeekFields.ISO.weekOfWeekBasedYear());
            boolean d=daily.size()<days&&daily.add(day);
            boolean w=weekly.size()<weeks&&weekly.add(week);
            if(d||w||m.pinned())verify(read(m.id()),verified,(phase,n,total,copied)->{});
            else expired.add(m.id());
        }
        var keep=new HashSet<String>();
        verified.forEach(content->keep.add(content.sha256()));
        for(UUID id:expired){
            Path old=batches.resolve(id.toString());
            Path trash=work.resolve("expired-"+id);
            Files.move(old,trash,StandardCopyOption.ATOMIC_MOVE);
            removeBatch(trash);
        }
        Instant grace=Instant.now().minus(Duration.ofHours(24));
        try(var dirs=Files.newDirectoryStream(pool)){
            for(var sub:dirs){
                String prefix=sub.getFileName().toString();
                if(!prefix.matches("[0-9a-f]{2}"))continue;
                try(var files=Files.newDirectoryStream(directory(sub))){
                    for(var path:files){
                        String name=path.getFileName().toString();
                        if(name.matches(prefix+"[a-f0-9]{62}")&&!keep.contains(name)
                                &&Files.isRegularFile(path,NOFOLLOW_LINKS)
                                &&Files.getLastModifiedTime(path,NOFOLLOW_LINKS).toInstant().isBefore(grace))
                            Files.delete(path);
                    }
                }
            }
        }
        return expired.size();
    }
}
