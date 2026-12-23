package cn.shiye.media;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListMultipartUploadsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;

@RestController
@RequestMapping("/api/v1/storage")
public class StorageController {
    private static final Logger log=LoggerFactory.getLogger(StorageController.class);
    private static final String ID="[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}";
    private static final Pattern MANAGED=Pattern.compile("original/"+ID+"|thumbnail/v1/"+ID+"[.]jpg");
    private final S3Client s3;
    private final String bucket;
    private final JdbcClient db;
    private final TransactionTemplate tx;

    public StorageController(S3Client s3,@Value("${shiye.storage.bucket}") String bucket,JdbcClient db,TransactionTemplate tx) {
        this.s3=s3;
        this.bucket=bucket;
        this.db=db;
        this.tx=tx;
    }

    public record Counts(long files,long bytes,long pending,long issues,long detached) {}
    public record Scan(OffsetDateTime requestedAt,OffsetDateTime finishedAt,boolean lastError) {}
    public record Issue(String name,String reason) {}
    public record Overview(Counts counts,Scan scan,List<Issue> problems) {}
    private record Finding(String key,String uploadId,String reason) {}

    private static final String REFERENCED="""
            (EXISTS (SELECT 1 FROM item_files WHERE asset_id=a.id)
            OR EXISTS (SELECT 1 FROM items WHERE cover_asset_id=a.id))
            """;

    @GetMapping("/overview")
    public Overview overview() {
        var counts=db.sql("""
                SELECT count(*) AS files,coalesce(sum(size_bytes),0)::bigint AS bytes,
                  count(*) FILTER (WHERE integrity_due_at IS NOT NULL) AS pending,
                  count(*) FILTER (WHERE integrity_issue IS NOT NULL) AS issues,
                  (SELECT count(*) FROM storage_findings) AS detached
                FROM assets a WHERE a.state='attached' AND
                """+REFERENCED).query(Counts.class).single();
        var scan=db.sql("SELECT requested_at,finished_at,last_error FROM storage_inventory").query(Scan.class).single();
        var problems=db.sql("""
                SELECT a.original_name AS name,a.integrity_issue AS reason FROM assets a
                WHERE a.state='attached' AND a.integrity_issue IS NOT NULL AND
                """+REFERENCED+"""
                UNION ALL SELECT object_key AS name,reason FROM storage_findings
                ORDER BY name LIMIT 30
                """).query(Issue.class).list();
        return new Overview(counts,scan,problems);
    }

    @PostMapping("/scan")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional
    public void enqueue() {
        int started=db.sql("""
                UPDATE storage_inventory SET requested_at=now(),finished_at=NULL,last_error=false
                WHERE id AND (requested_at IS NULL OR finished_at IS NOT NULL)
                """).update();
        if (started==0) return;
        db.sql("UPDATE assets a SET integrity_due_at=now() WHERE state='attached' AND "+REFERENCED).update();
        // 补偿遗漏的清理队列。实际清理仍受永久删除开关、保留期和二次引用检查约束。
        db.sql("""
                INSERT INTO asset_cleanup(asset_id)
                SELECT a.id FROM assets a WHERE a.state='attached'
                AND NOT EXISTS (SELECT 1 FROM uploads WHERE asset_id=a.id) AND NOT
                """+REFERENCED+" ON CONFLICT(asset_id) DO NOTHING").update();
    }

    @Scheduled(initialDelay=15000,fixedDelay=10000)
    public void inventory() {
        if (!db.sql("SELECT requested_at IS NOT NULL AND finished_at IS NULL FROM storage_inventory")
                .query(Boolean.class).single()) return;
        try {
            var found=new ArrayList<Finding>();
            // 仅列举拾页使用的键格式。异常中断时保留上次成功的清单。
            for (String prefix:List.of("original/","thumbnail/v1/")) {
                var request=ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).build();
                for (var page:s3.listObjectsV2Paginator(request)) {
                    List<String> keys=page.contents().stream().map(o->o.key())
                            .filter(k->MANAGED.matcher(k).matches()).toList();
                    if (keys.isEmpty()) continue;
                    Set<String> unknown=new HashSet<>(keys);
                    unknown.removeAll(db.sql("""
                            SELECT object_key FROM assets WHERE object_key IN (:keys)
                            UNION SELECT thumbnail_key FROM assets WHERE thumbnail_key IN (:keys)
                            UNION SELECT 'thumbnail/v1/'||id::text||'.jpg' FROM assets
                              WHERE kind='photo' AND 'thumbnail/v1/'||id::text||'.jpg' IN (:keys)
                            """).param("keys",keys).query(String.class).list());
                    for (String key:unknown) found.add(new Finding(key,"","未找到对应的文件记录"));
                }
            }
            var uploads=ListMultipartUploadsRequest.builder().bucket(bucket).prefix("original/").build();
            for (var page:s3.listMultipartUploadsPaginator(uploads)) {
                for (var upload:page.uploads()) {
                    if (!MANAGED.matcher(upload.key()).matches()) continue;
                    boolean tracked=db.sql("""
                            SELECT EXISTS(SELECT 1 FROM assets a JOIN uploads u ON a.id=u.asset_id
                            WHERE a.object_key=? AND u.storage_upload_id=?)
                            """).params(upload.key(),upload.uploadId()).query(Boolean.class).single();
                    if (!tracked) found.add(new Finding(upload.key(),upload.uploadId(),"未关联的分片会话"));
                }
            }
            tx.executeWithoutResult(status->{
                db.sql("DELETE FROM storage_findings").update();
                for (var f:found) db.sql("""
                        INSERT INTO storage_findings(object_key,upload_id,reason) VALUES(?,?,?)
                        ON CONFLICT DO NOTHING
                        """).params(f.key,f.uploadId,f.reason).update();
                db.sql("UPDATE storage_inventory SET finished_at=now(),last_error=false").update();
            });
        } catch (RuntimeException error) {
            log.warn("storage inventory deferred cause={}",error.getClass().getSimpleName());
            db.sql("UPDATE storage_inventory SET finished_at=now(),last_error=true").update();
        }
    }
}
