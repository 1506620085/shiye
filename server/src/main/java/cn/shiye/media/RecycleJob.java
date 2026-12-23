package cn.shiye.media;

import java.util.*;
import cn.shiye.backup.PurgeGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;

/** 未显式启用时只做软删除。回收站保留期内，物品引用的附件也受保护。 */
@Component
@ConditionalOnProperty(name="shiye.purge-enabled",havingValue="true")
public class RecycleJob {
    private static final Logger log=LoggerFactory.getLogger(RecycleJob.class);
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final S3Client s3;
    private final String bucket;
    private final PurgeGate gate;

    public RecycleJob(JdbcClient db, TransactionTemplate tx, S3Client s3, PurgeGate gate,
                      @Value("${shiye.storage.bucket}") String bucket) {
        this.db=db;
        this.tx=tx;
        this.s3=s3;
        this.bucket=bucket;
        this.gate=gate;
    }

    public record Target(String objectKey,String thumbnailKey,String kind) {}

    @Scheduled(initialDelay=3600000, fixedDelay=3600000)
    public void run() {
        if (!gate.acquire()) return;
        try { purge(); } finally { gate.release(); }
    }

    private void purge() {
        tx.executeWithoutResult(status -> {
            List<UUID> expired=db.sql("""
                    SELECT id FROM items WHERE deleted_at < now()-interval '30 days'
                    ORDER BY deleted_at LIMIT 25 FOR UPDATE SKIP LOCKED
                    """).query(UUID.class).list();
            for (UUID id:expired) {
                db.sql("""
                        INSERT INTO asset_cleanup(asset_id,due_at)
                        SELECT asset_id,now() FROM item_files WHERE item_id=?
                        UNION SELECT cover_asset_id,now() FROM items WHERE id=? AND cover_asset_id IS NOT NULL
                        ON CONFLICT(asset_id) DO NOTHING
                        """).params(id,id).update();
                db.sql("DELETE FROM items WHERE id=? AND deleted_at IS NOT NULL").param(id).update();
            }
        });
        var ids=db.sql("SELECT asset_id FROM asset_cleanup WHERE due_at<=now() ORDER BY due_at LIMIT 100")
                .query(UUID.class).list();
        for (UUID id:ids) {
            try {
                Optional<Target> claimed=db.sql("""
                        UPDATE assets a SET state='discarding'
                        WHERE a.id=? AND a.state IN ('attached','discarding')
                          AND NOT EXISTS(SELECT 1 FROM item_files WHERE asset_id=a.id)
                          AND NOT EXISTS(SELECT 1 FROM items WHERE cover_asset_id=a.id)
                          AND NOT EXISTS(SELECT 1 FROM uploads WHERE asset_id=a.id)
                        RETURNING object_key,thumbnail_key,kind
                        """).param(id).query(Target.class).optional();
                if (claimed.isEmpty()) {
                    db.sql("DELETE FROM asset_cleanup WHERE asset_id=?").param(id).update();
                    continue;
                }
                Target target=claimed.get();
                if (target.thumbnailKey!=null) deleteKey(target.thumbnailKey);
                else if ("photo".equals(target.kind)) deleteKey(ThumbnailJob.key(id));
                deleteKey(target.objectKey);
                db.sql("DELETE FROM assets WHERE id=? AND state='discarding'").param(id).update();
            } catch (RuntimeException ex) {
                log.warn("recycle retry id={} cause={}",id,ex.getClass().getSimpleName());
                db.sql("UPDATE asset_cleanup SET attempts=attempts+1,due_at=now()+interval '1 hour' WHERE asset_id=?")
                        .param(id).update();
            }
        }
    }

    private void deleteKey(String key) {
        s3.deleteObject(b -> b.bucket(bucket).key(key));
    }
}
