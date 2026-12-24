package cn.shiye.backup;

import cn.shiye.http.Problem;
import java.io.*;
import java.nio.file.*;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;

@RestController
@RequestMapping("/api/v1/backups")
public class BackupController {
    private static final Logger log=LoggerFactory.getLogger(BackupController.class);
    private final JdbcClient db;
    private final S3Client s3;
    private final PurgeGate gate;
    private final Environment env;
    private final Clock clock;
    private final boolean enabled,schedule,prune;
    private final LocalTime time;
    private final int days,weeks;
    private final String bucket,jar,bin;
    private final Path root;
    private volatile boolean ready;
    private boolean uncertainClaim;
    // fixedDelay 单线程串行消费。数据库短暂掉线时，在下一轮领取任务前优先补记结果。
    private Completion pending;
    private record Completion(UUID id,String state,String phase,String error){}

    public BackupController(JdbcClient db,S3Client s3,PurgeGate gate,Environment env,Clock clock,
                            @Value("${shiye.storage.bucket}") String bucket){
        this.db=db;
        this.s3=s3;
        this.gate=gate;
        this.env=env;
        this.clock=clock;
        this.bucket=bucket;
        enabled=Boolean.parseBoolean(config("enabled"));
        schedule=enabled&&Boolean.parseBoolean(config("schedule"));
        prune=enabled&&Boolean.parseBoolean(config("prune"));
        days=Integer.parseInt(config("days"));
        weeks=Integer.parseInt(config("weeks"));
        time=LocalTime.parse(config("time"));
        jar=config("jar");
        bin=config("pg-bin");
        root=Path.of(config("directory"));
        if(enabled&&(days<1||weeks<1||!root.isAbsolute()))throw new IllegalArgumentException("备份目录或保留周期无效");
    }

    private String config(String key){return env.getRequiredProperty("shiye.backup."+key);}
    public record Job(UUID id,String operation,UUID batchId,String state,String phase,int processed,int total,
                      long copiedBytes,String errorCode,boolean cancelRequested,OffsetDateTime requestedAt,
                      OffsetDateTime startedAt,OffsetDateTime finishedAt,LocalDate scheduledFor){}
    public record Status(boolean enabled,boolean schedule,String time,String zone,boolean prune,int days,int weeks,
                         boolean includesJar,List<Job> jobs){}
    public record Enqueued(UUID id){}

    @EventListener(ApplicationReadyEvent.class)
    public void initialize(){
        closeInterrupted();
        ready=true;
    }
    private void closeInterrupted(){
        db.sql("""
                UPDATE backup_jobs SET state='failed',finished_at=now(),phase='上次运行中断，请检查已提交批次',
                    error_code='INTERRUPTED' WHERE state='running'
                """).update();
    }

    @GetMapping
    public Status status(){
        var recent=db.sql("SELECT * FROM backup_jobs ORDER BY requested_at DESC LIMIT 50").query(Job.class).list();
        return new Status(enabled,schedule,time.toString(),clock.getZone().getId(),prune,days,weeks,!jar.isBlank(),recent);
    }
    private void requireEnabled(){
        if(!enabled)throw Problem.conflict("尚未启用备份，请先配置独立备份目录");
    }
    @GetMapping("/batches")
    public List<ArchiveStore.Batch> batches(){
        requireEnabled();
        try(var store=new ArchiveStore(root)){
            return store.list();
        }catch(IOException|RuntimeException e){throw Problem.conflict("备份介质不可用、目录被占用或清单异常");}
    }
    private UUID enqueue(String op,UUID batch,LocalDate date){
        UUID id=UUID.randomUUID();
        if(op.equals("backup"))batch=id;
        int rows=db.sql("""
                INSERT INTO backup_jobs(id,operation,batch_id,scheduled_for,state)
                VALUES(?,?,?,?,'queued') ON CONFLICT DO NOTHING
                """).params(id,op,batch,date).update();
        return rows==1?id:null;
    }
    private Enqueued request(String op,UUID batch){
        UUID id=enqueue(op,batch,null);
        if(id==null)throw Problem.conflict("已有任务在运行或排队");
        return new Enqueued(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Enqueued manual(){requireEnabled();return request("backup",null);}

    @PostMapping("/{id}/verify")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Enqueued verify(@PathVariable UUID id){requireEnabled();return request("verify",id);}

    @PostMapping("/rebuild-thumbnails")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Enqueued thumbnails(){return request("rebuild",null);}

    @PostMapping("/jobs/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id){
        if(db.sql("""
                UPDATE backup_jobs SET cancel_requested=true,
                    phase=CASE WHEN state='queued' THEN '已取消' ELSE phase END,
                    finished_at=CASE WHEN state='queued' THEN now() ELSE finished_at END,
                    state=CASE WHEN state='queued' THEN 'cancelled' ELSE state END
                WHERE id=? AND (state='queued' OR
                      (state='running' AND phase<>'提交批次' AND operation<>'rebuild'))
                """).param(id).update()==0)throw Problem.conflict("任务已结束或已进入不可取消的提交阶段");
    }

    @Scheduled(initialDelay=8000,fixedDelay=10000)
    public void run(){
        if(!ready)return;
        persistCompletion();
        if(uncertainClaim){
            closeInterrupted();
            uncertainClaim=false;
        }
        var now=ZonedDateTime.now(clock);
        if(schedule&&!now.toLocalTime().isBefore(time)&&!db.sql(
                "SELECT EXISTS(SELECT 1 FROM backup_jobs WHERE scheduled_for=?)")
                .param(now.toLocalDate()).query(Boolean.class).single())
            enqueue("backup",null,now.toLocalDate());
        Optional<Job> claimed;
        try{
            claimed=db.sql("""
                UPDATE backup_jobs SET state='running',started_at=now(),phase='准备中'
                WHERE state='queued' RETURNING *
                """).query(Job.class).optional();
        }catch(RuntimeException ex){
            // 连接可能在 PostgreSQL 已提交领取但客户端尚未收到结果时断开。
            uncertainClaim=true;
            throw ex;
        }
        claimed.ifPresent(this::execute);
    }

    private void execute(Job job){
        String state="success",phase="已完成",error=null;
        try {
            if("rebuild".equals(job.operation())){
                int count=db.sql("""
                        UPDATE assets a SET thumbnail_key=NULL,thumbnail_due_at=now(),thumbnail_attempts=0
                        WHERE a.kind='photo' AND a.state='attached' AND
                          (EXISTS(SELECT 1 FROM item_files WHERE asset_id=a.id)
                           OR EXISTS(SELECT 1 FROM items WHERE cover_asset_id=a.id))
                        """).update();
                phase="已将 "+count+" 张照片加入重建队列";
            } else {
                requireEnabled();
                try(var store=ArchiveStore.forJob(root)){
                    var progress=new Tracker(job.id());
                    if("verify".equals(job.operation())){
                        store.verify(job.batchId(),progress);
                        phase="归档与原件摘要一致";
                    }else{
                        gate.await();
                        try{backup(store,job.id(),progress);}
                        finally{gate.release();}
                        phase="批次已提交";
                        if(prune){
                            try{
                                int expired=store.prune(days,weeks,clock.getZone());
                                phase+="，已清理 "+expired+" 个过期批次";
                            }catch(Exception incomplete){
                                phase+="，过期清理未完成";
                                error="PRUNE_FAILED";
                                log.warn("retention incomplete job={} cause={}",job.id(),incomplete.getClass().getSimpleName());
                            }
                        }
                    }
                }
            }
        } catch(CancellationException cancelled){
            state="cancelled";phase="已停止";
        } catch(Exception failure){
            state="failed";
            error=failure.getClass().getSimpleName();
            if(failure instanceof SdkException)phase="RustFS 读取失败，请检查原件和连接";
            else if(failure instanceof SQLException||failure instanceof org.springframework.dao.DataAccessException)
                phase="数据库连接、归档或隔离库操作失败";
            else if(failure instanceof IllegalStateException)phase="原件状态或基线异常，请先核对存储";
            else if(failure instanceof IOException io){
                phase=ioFailure(io);
            }
            else phase="任务未完成，请检查配置和介质";
            log.error("archive job={} cause={}",job.id(),error);
        }
        pending=new Completion(job.id(),state,phase,error);
        persistCompletion();
    }
    static String ioFailure(IOException failure){
        if(failure instanceof ArchiveStore.InsufficientSpaceException)
            return "备份介质空间不足，请释放空间后重试";
        if(failure instanceof ArchiveStore.IntegrityException)
            return "备份文件长度或摘要不符，请检查介质并保留其他副本";
        if(failure instanceof NoSuchFileException)
            return "归档或应用文件缺失，请检查备份介质和应用包";
        return "归档文件或 PostgreSQL 工具异常，请检查介质和工具配置";
    }
    private void persistCompletion(){
        if(pending==null)return;
        db.sql("""
                UPDATE backup_jobs SET state=?,phase=?,error_code=?,finished_at=now()
                WHERE id=? AND state='running'
                """).params(pending.state(),pending.phase(),pending.error(),pending.id()).update();
        pending=null;
    }
    private void backup(ArchiveStore store,UUID id,Tracker progress)throws Exception {
        String user=env.getRequiredProperty("spring.datasource.username");
        String password=env.getRequiredProperty("spring.datasource.password");
        var source=new Postgres(env.getRequiredProperty("spring.datasource.url"),user,password,bin);
        String scratchUrl=config("scratch-url"),scratchUser=config("scratch-user");
        if(!scratchUrl.isBlank()&&scratchUser.isBlank())throw new IllegalArgumentException("SCRATCH_USER");
        var scratch=new Postgres(scratchUrl.isBlank()?source.url("postgres"):scratchUrl,
                scratchUser.isBlank()?user:scratchUser,scratchUser.isBlank()?password:config("scratch-password"),bin);
        store.backup(id,source,scratch,s3,bucket,jar,progress);
    }

    private final class Tracker implements ArchiveStore.Progress {
        private final UUID id;
        private long last;
        private String previous="";
        Tracker(UUID id){this.id=id;}
        public void update(String phase,int processed,int total,long bytes){
            long now=System.nanoTime();
            if(phase.equals(previous)&&processed!=total&&now-last<1_000_000_000L)return;
            previous=phase;
            last=now;
            int updated=db.sql("""
                    UPDATE backup_jobs SET phase=?,processed=?,total=?,copied_bytes=?
                    WHERE id=? AND state='running' AND NOT cancel_requested
                    """).params(phase,processed,total,bytes,id).update();
            if(updated!=1)throw new CancellationException();
        }
    }
}
