package cn.shiye.media;

import cn.shiye.http.Problem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import static software.amazon.awssdk.core.sync.RequestBody.fromBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

@RestController
@RequestMapping("/api/v1/uploads")
public class UploadController {
    private static final int PART_SIZE = OriginalInspector.PART_SIZE;
    private static final Logger log = LoggerFactory.getLogger(UploadController.class);
    // 首版单实例。同一任务串行处理，避免上传、合并与取消相互覆盖。
    private final Object[] locks = IntStream.range(0,128).mapToObj(i -> new Object()).toArray();
    private final Semaphore slots = new Semaphore(3);
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final S3Client s3;
    private final OriginalInspector inspector;
    private final String bucket;

    public UploadController(JdbcClient db, TransactionTemplate tx, S3Client s3, OriginalInspector inspector,
                            @Value("${shiye.storage.bucket}") String bucket) {
        this.db = db;
        this.tx = tx;
        this.s3 = s3;
        this.inspector = inspector;
        this.bucket = bucket;
    }

    public record Start(@NotNull UUID id, @NotBlank @Size(max=255) String name,
                        @Positive @Max(2147483648L) long size) {}
    public record Progress(UUID id, String state, int partSize, List<Integer> parts,
                           Map<Integer,String> checksums) {}
    public record PartDigest(int partNo,String sha256) {}
    public record Job(UUID id, String key, String name, long size, String mime, String state, String remote) {
        int count() { return (int)((size+PART_SIZE-1)/PART_SIZE); }
    }

    private Object lock(UUID id) { return locks[Math.floorMod(id.hashCode(), locks.length)]; }
    private Optional<Job> find(UUID id) {
        return db.sql("""
                SELECT a.id,a.object_key AS key,a.original_name AS name,a.size_bytes AS size,
                       a.mime,a.state,u.storage_upload_id AS remote
                FROM assets a JOIN uploads u ON a.id=u.asset_id WHERE a.id=?
                """).param(id).query(Job.class).optional();
    }

    private Job require(UUID id) {
        Job j = find(id).orElseThrow(() -> Problem.missing("上传任务不存在或已结束"));
        if ("discarding".equals(j.state)) throw Problem.conflict("上传已取消");
        return j;
    }

    @GetMapping("/{id}")
    public Progress progress(@PathVariable UUID id) {
        Job j = require(id);
        Map<Integer,String> hashes=new LinkedHashMap<>();
        for (var part:db.sql("SELECT part_no,sha256 FROM upload_parts WHERE asset_id=? ORDER BY part_no")
                .param(id).query(PartDigest.class).list()) hashes.put(part.partNo,part.sha256);
        return new Progress(id,j.state,PART_SIZE,List.copyOf(hashes.keySet()),hashes);
    }

    @PostMapping
    public Progress start(@Valid @RequestBody Start input) {
        UUID id = input.id;
        synchronized (lock(id)) {
            FileFormat type = FileFormat.of(input.name);
            if (find(id).isEmpty()) {
                tx.executeWithoutResult(status -> {
                    db.sql("""
                            INSERT INTO assets(id,object_key,original_name,kind,mime,size_bytes,state)
                            VALUES(?,?,?,?,?,?,'pending')
                            """).params(id,"original/"+UUID.randomUUID(),input.name,type.kind,type.mime,input.size).update();
                    db.sql("INSERT INTO uploads(asset_id) VALUES(?)").param(id).update();
                });
            }
            Job j = require(id);
            if (!j.name.equals(input.name) || j.size != input.size) throw Problem.conflict("任务与文件不匹配");
            if (j.remote == null && j.state.equals("pending")) {
                String remote = s3.createMultipartUpload(b -> b.bucket(bucket).key(j.key).contentType(j.mime)).uploadId();
                try {
                    db.sql("UPDATE uploads SET storage_upload_id=? WHERE asset_id=?").params(remote,id).update();
                } catch (RuntimeException error) {
                    abort(j.key,remote);
                    throw error;
                }
            }
            return progress(id);
        }
    }

    @PutMapping(value="/{id}/parts/{number}", consumes="application/octet-stream")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void put(@PathVariable UUID id, @PathVariable int number, HttpServletRequest request) throws IOException {
        if (!slots.tryAcquire()) throw new Problem(HttpStatus.TOO_MANY_REQUESTS,"BUSY","上传繁忙，请稍后重试");
        try {
            synchronized (lock(id)) {
                Job j = require(id);
                if (!j.state.equals("pending") || j.remote == null) throw Problem.conflict("任务不可写");
                if (number < 1 || number > j.count()) throw Problem.invalid("分片编号无效");
                int size = (int)Math.min(PART_SIZE, j.size-(number-1L)*PART_SIZE);
                byte[] data = request.getInputStream().readNBytes(size+1);
                if (data.length != size) throw Problem.invalid("分片长度不正确");
                if (number == 1) FileFormat.of(j.name).checkHeader(data);
                String hash=checksum(data);
                var saved=db.sql("SELECT sha256 FROM upload_parts WHERE asset_id=? AND part_no=? AND sha256 IS NOT NULL")
                        .params(id,number).query(String.class).optional();
                if (saved.isPresent()) {
                    if (!saved.get().equals(hash)) throw Problem.conflict("分片与原文件不一致，请重新选择文件");
                    return;
                }
                String etag = s3.uploadPart(b -> b.bucket(bucket).key(j.key).uploadId(j.remote)
                        .partNumber(number), fromBytes(data)).eTag();
                tx.executeWithoutResult(status -> {
                    db.sql("""
                            INSERT INTO upload_parts(asset_id,part_no,etag,size_bytes,sha256) VALUES(?,?,?,?,?)
                            ON CONFLICT(asset_id,part_no) DO UPDATE
                              SET etag=excluded.etag,size_bytes=excluded.size_bytes,sha256=excluded.sha256
                            """).params(id,number,etag,size,hash).update();
                    db.sql("UPDATE uploads SET expires_at=now()+interval '24 hours' WHERE asset_id=?").param(id).update();
                });
            }
        } finally {
            slots.release();
        }
    }

    private static String checksum(byte[] bytes) {
        return HexFormat.of().formatHex(OriginalInspector.sha256().digest(bytes));
    }

    private boolean exists(Job j) {
        try {
            var head = s3.headObject(b -> b.bucket(bucket).key(j.key));
            if (head.contentLength() != j.size) throw Problem.conflict("存储文件长度异常");
            return true;
        } catch (S3Exception e) {
            if (e.statusCode()==404) return false;
            throw e;
        }
    }

    @PostMapping("/{id}/complete")
    public Map<String,UUID> complete(@PathVariable UUID id) {
        synchronized (lock(id)) {
            Job j = require(id);
            if (j.state.equals("pending")) {
                var parts = db.sql("SELECT part_no,etag FROM upload_parts WHERE asset_id=? ORDER BY part_no")
                        .param(id).query((rs,n) -> CompletedPart.builder().partNumber(rs.getInt(1))
                                .eTag(rs.getString(2)).build()).list();
                if (parts.size()!=j.count()) throw Problem.conflict("仍有分片未上传");
                var hashes=progress(id).checksums();
                if (hashes.size()!=j.count()||hashes.containsValue(null))
                    throw Problem.conflict("旧任务缺少分片摘要，请移除后重新添加原件");
                // 合并已成功但数据库更新失败时，重试读回原件，避免再次合并。
                if (!exists(j)) {
                    s3.completeMultipartUpload(b -> b.bucket(bucket).key(j.key).uploadId(j.remote)
                            .multipartUpload(m -> m.parts(parts)));
                    if (!exists(j)) throw Problem.conflict("存储尚未完成合并");
                }
                String digest=inspector.inspect(j.key,j.name,j.size,hashes);
                tx.executeWithoutResult(status -> {
                    int changed=db.sql("""
                            UPDATE assets SET state='ready',digest=?,integrity_checked_at=now(),
                                   integrity_due_at=NULL,integrity_issue=NULL
                            WHERE id=? AND state='pending'
                            """).params(digest,id).update();
                    if (changed!=1) throw Problem.conflict("上传任务已变更");
                    db.sql("UPDATE uploads SET expires_at=now()+interval '24 hours' WHERE asset_id=?")
                            .param(id).update();
                });
            }
            return Map.of("assetId",id);
        }
    }

    private void abort(String key, String remote) {
        try {
            s3.abortMultipartUpload(b -> b.bucket(bucket).key(key).uploadId(remote));
        } catch (S3Exception ex) {
            if (ex.statusCode()!=404) throw ex;
        }
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id) {
        discard(id,false);
    }

    private void discard(UUID id, boolean expiredOnly) {
        synchronized (lock(id)) {
            Job j = find(id).orElse(null);
            if (j==null) return;
            int claimed = db.sql("""
                    UPDATE assets SET state='discarding'
                    WHERE id=? AND state IN ('pending','ready','discarding')
                      AND EXISTS (SELECT 1 FROM uploads WHERE asset_id=? AND (expires_at<=now() OR ?))
                      AND NOT EXISTS (SELECT 1 FROM item_files WHERE asset_id=?)
                      AND NOT EXISTS (SELECT 1 FROM items WHERE cover_asset_id=?)
                    """).params(id,id,!expiredOnly,id,id).update();
            if (claimed==0) return;
            if (j.remote!=null) abort(j.key,j.remote);
            s3.deleteObject(b -> b.bucket(bucket).key(j.key));
            db.sql("DELETE FROM assets WHERE id=? AND state='discarding'").param(id).update();
        }
    }

    @Scheduled(fixedDelay=900000, initialDelay=900000)
    public void expire() {
        var ids = db.sql("SELECT asset_id FROM uploads WHERE expires_at<=now() ORDER BY expires_at LIMIT 50")
                .query(UUID.class).list();
        for (UUID id : ids) {
            try { discard(id,true); }
            catch (RuntimeException ex) { log.warn("cleanup deferred id={} cause={}",id,ex.getClass().getSimpleName()); }
        }
    }
}
