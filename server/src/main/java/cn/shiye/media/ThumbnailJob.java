package cn.shiye.media;

import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

@Component
public class ThumbnailJob {
    private static final Logger log=LoggerFactory.getLogger(ThumbnailJob.class);
    private final JdbcClient db;
    private final S3Client s3;
    private final String bucket;

    public ThumbnailJob(JdbcClient db,S3Client s3,@Value("${shiye.storage.bucket}") String bucket) {
        this.db=db;
        this.s3=s3;
        this.bucket=bucket;
    }

    public record Work(UUID id,String objectKey,long sizeBytes) {}

    static String key(UUID id) { return "thumbnail/v1/"+id+".jpg"; }

    // 单实例串行解码。查询结束即释放数据库连接，避免在对象传输时持有事务。
    @Scheduled(initialDelay=2000,fixedDelay=2000)
    public void generate() {
        var jobs=db.sql("""
                SELECT a.id,a.object_key,a.size_bytes FROM assets a
                WHERE a.kind='photo' AND a.thumbnail_key IS NULL AND a.thumbnail_due_at<=now()
                  AND
                """+ContentController.VISIBLE+"""
                ORDER BY a.thumbnail_due_at,a.id LIMIT 6
                """).query(Work.class).list();
        for (Work job:jobs) {
            try {
                process(job);
            } catch (IOException | RuntimeException error) {
                log.warn("thumbnail deferred id={} cause={}",job.id,error.getClass().getSimpleName());
                db.sql("""
                        UPDATE assets SET thumbnail_attempts=thumbnail_attempts+1,
                          thumbnail_due_at=now()+CASE thumbnail_attempts
                            WHEN 0 THEN interval '15 seconds' WHEN 1 THEN interval '2 minutes'
                            ELSE interval '1 hour' END
                        WHERE id=? AND thumbnail_key IS NULL AND state='attached'
                        """).param(job.id).update();
            }
        }
    }

    private void process(Work job) throws IOException {
        if (job.sizeBytes>PhotoScaler.MAX_BYTES) {
            skip(job.id);
            return;
        }
        byte[] original;
        try (var stream=s3.getObject(b->b.bucket(bucket).key(job.objectKey))) {
            if (stream.response().contentLength()!=job.sizeBytes) {
                stream.abort();
                throw new IOException("原件长度异常");
            }
            original=stream.readNBytes((int)job.sizeBytes);
            if (original.length!=job.sizeBytes) throw new IOException("原件读取中断");
        }
        byte[] jpeg;
        try {
            jpeg=PhotoScaler.jpeg(original);
        } catch (IOException | RuntimeException unsupported) {
            skip(job.id);
            return;
        }
        // 进程中断后的重试仍写入同一派生键，不覆盖原件。
        String key=key(job.id);
        s3.putObject(b->b.bucket(bucket).key(key).contentType("image/jpeg"),RequestBody.fromBytes(jpeg));
        int saved=db.sql("""
                UPDATE assets SET thumbnail_key=?,thumbnail_due_at=NULL,thumbnail_attempts=0
                WHERE id=? AND state='attached' AND thumbnail_key IS NULL
                """).params(key,job.id).update();
        if (saved==0) s3.deleteObject(b->b.bucket(bucket).key(key));
    }

    private void skip(UUID id) {
        db.sql("UPDATE assets SET thumbnail_due_at=NULL WHERE id=? AND thumbnail_key IS NULL")
            .param(id).update();
        log.info("thumbnail skipped id={}",id);
    }
}
