package cn.shiye.backup;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

/** 在 Spring Boot 启动前分流。离线操作不会加载正式库配置、Flyway 或定时任务。 */
public final class RecoveryCli {
    private RecoveryCli(){}
    private static String required(String key){
        var value=System.getenv("SHIYE_RESTORE_"+key);
        if(value==null||value.isBlank())throw new IllegalArgumentException("SHIYE_RESTORE_"+key);
        return value;
    }
    public static int run(String[] args) {
        String phase="参数或备份目录";
        try {
            if(args.length<3)throw new IllegalArgumentException();
            Path root=Path.of(args[2]).normalize();
            if(!root.isAbsolute())throw new IllegalArgumentException();
            String action=args[1];
            if(action.equals("init")){
                ArchiveStore.init(root);
                System.out.println("已初始化独立备份目录");
                return 0;
            }
            try(var store=new ArchiveStore(root)){
                if(action.equals("list")){
                    for(var m:store.list())System.out.printf("%s  %s  Flyway %s  原件 %d  JAR %s  固定 %s%n",
                            m.id(),Instant.ofEpochMilli(m.created()),m.schema(),m.files(),m.jar(),m.pinned());
                    return 0;
                }
                if(args.length<4)throw new IllegalArgumentException();
                UUID batch=UUID.fromString(args[3]);
                if(action.equals("pin")||action.equals("unpin")){
                    store.pin(batch,action.equals("pin"));
                    System.out.println("批次固定状态已更新 "+batch);
                    return 0;
                }
                if(!Set.of("verify","restore","rollback").contains(action))throw new IllegalArgumentException();
                phase="归档完整性";
                var manifest=store.verify(batch,(label,n,total,copied)->{
                    if(n%100==0||n==total)System.out.printf("%s %d/%d%n",label,n,total);
                });
                if(action.equals("verify"))return 0;
                phase="恢复输出目录";
                if(args.length!=5)throw new IllegalArgumentException();
                var output=Path.of(args[4]).normalize();
                if(!output.isAbsolute()||output.getParent()==null||
                        output.getParent().toRealPath().startsWith(root.toRealPath())||Files.exists(output))
                    throw new IllegalArgumentException();
                if(action.equals("rollback")&&manifest.jar()==null){
                    System.err.println("该批次未归档应用 JAR，无法回退版本");
                    return 1;
                }
                phase="隔离还原";
                restore(store,manifest,output,action);
                return 0;
            }
        }catch(Exception failure){
            System.err.println("未完成 · "+phase+" · "+failure.getClass().getSimpleName());
            if(failure instanceof IllegalArgumentException&&failure.getMessage()!=null
                    &&failure.getMessage().matches("SHIYE_RESTORE_[A-Z_]+"))
                System.err.println("缺少配置 "+failure.getMessage());
            return 1;
        }
    }

    private static void restore(ArchiveStore store,ArchiveStore.Manifest archive,Path output,String action) throws Exception {
        var started=Instant.now();
        var postgres=new Postgres(required("URL"),required("USER"),required("PASSWORD"),System.getenv().getOrDefault("SHIYE_PG_BIN",""));
        var endpoint=URI.create(required("ENDPOINT"));
        if(endpoint.getUserInfo()!=null||endpoint.getHost()==null||endpoint.getQuery()!=null||
                !Set.of("http","https").contains(endpoint.getScheme()))throw new IllegalArgumentException();
        String region=System.getenv().getOrDefault("SHIYE_RESTORE_REGION","us-east-1");
        var credentials=AwsBasicCredentials.create(required("ACCESS_KEY"),required("SECRET_KEY"));
        String bucket="shiye-restore-"+UUID.randomUUID().toString().replace("-","");
        // 只写新目录、新库和新桶。输出凭据由操作者另行提供。
        Files.createDirectory(output);
        Path journal=output.resolve("progress.log");
        Files.writeString(journal,"batch="+archive.id()+"\nstarted="+started+"\n",StandardOpenOption.CREATE_NEW);
        if(archive.jar()!=null){
            var jar=output.resolve("shiye.jar");
            Files.copy(store.object(archive.jar()),jar);
            ArchiveStore.check(jar,archive.jar());
        }
        String name=postgres.create("shiye_restore_");
        record(journal,"database="+name);
        postgres.restore(name,store.dump(archive.id()));
        try(var c=postgres.open(name)){
            if(!archive.snapshot().equals(Snapshot.read(c)))throw new IOException("CATALOG_MISMATCH");
            Snapshot.prepareRestored(c);
            if(!archive.snapshot().equals(Snapshot.read(c)))throw new IOException("CATALOG_CHANGED");
        }
        record(journal,"catalog=matched");
        try(var s3=S3Client.builder().endpointOverride(endpoint).region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(credentials)).forcePathStyle(true)
                .overrideConfiguration(config->config.apiCallTimeout(Duration.ofMinutes(15))).build()){
            s3.createBucket(b->b.bucket(bucket));
            record(journal,"bucket="+bucket);
            int count=0;
            for(var o:archive.snapshot().originals()){
                var content=ArchiveStore.content(o);
                s3.putObject(b->b.bucket(bucket).key(o.key()).contentType(o.mime()).ifNoneMatch("*"),
                        RequestBody.fromFile(store.object(content)));
                var request=GetObjectRequest.builder().bucket(bucket).key(o.key()).build();
                try(var body=s3.getObject(request)){
                    if(!ArchiveStore.digest(body).equals(content))throw new IOException("RESTORED_OBJECT_MISMATCH");
                }
                if(++count%100==0)record(journal,"read_back="+count);
            }
            record(journal,"verified="+count);
        }
        var result=new LinkedHashMap<String,Object>();
        result.put("format",1);
        result.put("operation",action);
        result.put("batch",archive.id());
        result.put("databaseUrl",postgres.url(name));
        result.put("endpoint",endpoint.toString());
        result.put("region",region);
        result.put("bucket",bucket);
        result.put("schema",archive.snapshot().schema());
        result.put("version",archive.version());
        result.put("jarSha256",archive.jar()==null?null:archive.jar().sha256());
        result.put("tables",archive.snapshot().tables());
        result.put("files",archive.snapshot().originals().size());
        result.put("elapsedSeconds",Duration.between(started,Instant.now()).toSeconds());
        var temp=output.resolve("receipt.partial");
        Files.write(temp,JsonMapper.builder().build().writeValueAsBytes(result),StandardOpenOption.CREATE_NEW);
        Files.move(temp,output.resolve("receipt.json"),StandardCopyOption.ATOMIC_MOVE);
        System.out.println("隔离恢复完成，未启动应用或切换入口。记录目录 "+output);
    }
    private static void record(Path journal,String text)throws IOException{
        System.out.println(text);
        Files.writeString(journal,text+"\n",StandardOpenOption.APPEND);
    }
}
