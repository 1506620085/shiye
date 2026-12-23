package cn.shiye.http;

import cn.shiye.catalog.CategoryController;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;

@RestController
@RequestMapping("/api/v1")
public class SystemController {
    private final Clock clock;
    private final JdbcTemplate db;
    private final S3Client s3;
    private final String bucket;

    public SystemController(Clock clock, JdbcTemplate db, S3Client s3, @Value("${shiye.storage.bucket}") String bucket) {
        this.clock = clock;
        this.db = db;
        this.s3 = s3;
        this.bucket = bucket;
    }

    @GetMapping("/settings")
    public Map<String,Object> settings() {
        return Map.of("zone", clock.getZone().getId(), "today", LocalDate.now(clock),
                "icons", CategoryController.ICONS, "maxBytes", 2L << 30);
    }

    @GetMapping("/health/live")
    public Map<String,Boolean> live() {
        return Map.of("live", true);
    }

    @GetMapping("/health/ready")
    public ResponseEntity<?> ready() {
        db.queryForObject("SELECT 1 FROM categories LIMIT 1", Integer.class);
        return ResponseEntity.ok(Map.of("database", true, "storage", storageAvailable()));
    }

    @GetMapping("/storage/status")
    public Map<String,Boolean> storage() {
        return Map.of("available", storageAvailable());
    }

    private boolean storageAvailable() {
        try {
            s3.headBucket(b -> b.bucket(bucket).overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(4))));
            return true;
        } catch (SdkException unavailable) {
            return false;
        }
    }
}
