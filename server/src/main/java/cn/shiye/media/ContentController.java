package cn.shiye.media;

import cn.shiye.http.Problem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpRange;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@RestController
@RequestMapping("/api/v1/assets")
public class ContentController {
    private final JdbcClient db;
    private final S3Client s3;
    private final String bucket;

    public ContentController(JdbcClient db, S3Client s3, @Value("${shiye.storage.bucket}") String bucket) {
        this.db = db;
        this.s3 = s3;
        this.bucket = bucket;
    }

    public record Resource(String objectKey, String originalName, String mime, long sizeBytes) {}
    public record Preview(String thumbnailKey, boolean pending) {}

    static final String VISIBLE = """
            a.state='attached' AND (
              EXISTS (SELECT 1 FROM item_files f JOIN items i ON i.id=f.item_id
                      WHERE f.asset_id=a.id AND i.deleted_at IS NULL)
              OR EXISTS (SELECT 1 FROM items WHERE cover_asset_id=a.id AND deleted_at IS NULL))
            """;

    @GetMapping("/{id}/thumbnail")
    public void thumbnail(@PathVariable UUID id, HttpServletRequest req, HttpServletResponse res) throws IOException {
        var preview=db.sql("SELECT a.thumbnail_key,(a.thumbnail_due_at IS NOT NULL) AS pending "+
                "FROM assets a WHERE a.id=? AND a.kind='photo' AND "+VISIBLE)
                .param(id).query(Preview.class).optional()
                .orElseThrow(()->Problem.missing("图片不存在或已删除"));
        String key=preview.thumbnailKey;
        if (key==null) {
            if (!preview.pending) throw Problem.missing("此图片仅提供原件");
            pending(res);
            return;
        }
        try {
            if ("HEAD".equals(req.getMethod())) {
                long length=s3.headObject(b->b.bucket(bucket).key(key)).contentLength();
                res.setContentType("image/jpeg");
                res.setContentLengthLong(length);
                return;
            }
            var get=GetObjectRequest.builder().bucket(bucket).key(key).build();
            try (var body=s3.getObject(get)) {
                if (body.response().contentLength()>2*1024*1024) {
                    body.abort();
                    throw Problem.missing("缩略图长度异常");
                }
                res.setContentType("image/jpeg");
                res.setContentLengthLong(body.response().contentLength());
                body.transferTo(res.getOutputStream());
            }
        } catch (S3Exception missing) {
            if (missing.statusCode()!=404) throw missing;
            // 恢复原件后若未同步派生图，下次访问时自动补建。
            db.sql("""
                    UPDATE assets SET thumbnail_key=NULL,thumbnail_due_at=now(),thumbnail_attempts=0
                    WHERE id=? AND thumbnail_key=? AND state='attached'
                    """).params(id,key).update();
            pending(res);
        }
    }

    private void pending(HttpServletResponse res) {
        res.setStatus(202);
        res.setHeader("Retry-After","3");
    }

    @GetMapping("/{id}/content")
    public void content(@PathVariable UUID id, @RequestParam(defaultValue="false") boolean download,
                        HttpServletRequest req, HttpServletResponse res) throws IOException {
        Resource file = db.sql("""
                SELECT a.object_key,a.original_name,a.mime,a.size_bytes FROM assets a
                WHERE a.id=? AND
                """+VISIBLE).param(id).query(Resource.class).optional()
                .orElseThrow(() -> Problem.missing("资料不存在或已删除"));

        long size = file.sizeBytes;
        long from = 0, to = size-1;
        String range = req.getHeader("Range");
        boolean partial = range!=null && req.getMethod().equals("GET");
        res.setHeader("Accept-Ranges","bytes");
        var get = GetObjectRequest.builder().bucket(bucket).key(file.objectKey);
        if (partial) {
            try {
                var ranges = HttpRange.parseRanges(range);
                if (ranges.size()!=1) throw new IllegalArgumentException();
                from = ranges.getFirst().getRangeStart(size);
                to = ranges.getFirst().getRangeEnd(size);
                if (from<0 || from>=size || to<from || to>=size) throw new IllegalArgumentException();
                get.range("bytes="+from+"-"+to);
            } catch (IllegalArgumentException invalid) {
                res.setStatus(416);
                res.setHeader("Content-Range","bytes */"+size);
                return;
            }
        }
        var disposition = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(file.originalName,StandardCharsets.UTF_8).build();
        if (req.getMethod().equals("HEAD")) {
            long actual=s3.headObject(b->b.bucket(bucket).key(file.objectKey)).contentLength();
            if(actual!=size)throw new Problem(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "STORAGE_ERROR","原件长度异常，请核对存储");
            res.setContentType(file.mime);
            res.setContentLengthLong(size);
            res.setHeader("Content-Disposition",disposition.toString());
            return;
        }
        try (var body = s3.getObject(get.build())) {
            if (partial) {
                res.setStatus(206);
                res.setHeader("Content-Range","bytes "+from+"-"+to+"/"+size);
            }
            res.setContentType(file.mime);
            res.setHeader("Content-Disposition",disposition.toString());
            res.setContentLengthLong(to-from+1);
            try {
                body.transferTo(res.getOutputStream());
            } catch (IOException interrupted) {
                body.abort();
                throw interrupted;
            }
        }
    }
}
