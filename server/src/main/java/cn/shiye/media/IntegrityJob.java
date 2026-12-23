package cn.shiye.media;

import cn.shiye.http.Problem;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Component
public class IntegrityJob {
    private static final Logger log=LoggerFactory.getLogger(IntegrityJob.class);
    private final JdbcClient db;
    private final OriginalInspector inspector;

    public IntegrityJob(JdbcClient db,OriginalInspector inspector) {
        this.db=db;
        this.inspector=inspector;
    }

    public record Asset(UUID id,String objectKey,String originalName,long sizeBytes,String digest) {}

    // 回收站内仍可恢复的原件同样保留基线。每次只处理一件，读取期间不持有数据库事务。
    @Scheduled(initialDelay=10000,fixedDelay=1500)
    public void run() {
        db.sql("""
                SELECT a.id,a.object_key,a.original_name,a.size_bytes,a.digest
                FROM assets a WHERE a.state='attached' AND a.integrity_due_at<=now()
                  AND (EXISTS (SELECT 1 FROM item_files WHERE asset_id=a.id)
                    OR EXISTS (SELECT 1 FROM items WHERE cover_asset_id=a.id))
                ORDER BY a.integrity_due_at,a.id LIMIT 1
                """).query(Asset.class).optional().ifPresent(this::inspect);
    }

    private void inspect(Asset asset) {
        String actual=null,issue=null;
        boolean retry=false;
        try {
            actual=inspector.inspect(asset.objectKey,asset.originalName,asset.sizeBytes,Map.of());
            if (asset.digest!=null&&!asset.digest.equals(actual)) issue="摘要不一致";
        } catch (S3Exception missing) {
            issue=missing.statusCode()==404?"原件缺失":"存储读取失败";
            retry=missing.statusCode()!=404;
        } catch (Problem invalid) {
            issue=invalid.getMessage();
            retry=invalid.retryable();
        } catch (RuntimeException unavailable) {
            issue="原件读取中断";
            retry=true;
        }
        if (issue!=null) log.warn("integrity issue asset={} retry={}",asset.id,retry);
        db.sql("""
                UPDATE assets SET digest=coalesce(digest,?),integrity_issue=?,integrity_checked_at=now(),
                  integrity_due_at=CASE WHEN ? THEN now()+interval '10 minutes' ELSE NULL END
                WHERE id=? AND object_key=? AND state='attached'
                """).params(actual,issue,retry,asset.id,asset.objectKey).update();
    }
}
