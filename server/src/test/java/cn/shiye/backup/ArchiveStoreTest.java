package cn.shiye.backup;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveStoreTest {
    @TempDir Path temp;

    private UUID batch(Path root,String time) throws Exception {
        UUID id=UUID.randomUUID();
        var dir=Files.createDirectory(root.resolve("batches").resolve(id.toString()));
        var dump=Files.writeString(dir.resolve("database.dump"),"test "+id);
        var manifest=new ArchiveStore.Manifest(1,id,Instant.parse(time).toEpochMilli(),"test",
                ArchiveStore.digest(dump),null,new Snapshot("9",Map.of(),List.of()),0);
        var list=Files.write(dir.resolve("manifest.json"),JsonMapper.builder().build().writeValueAsBytes(manifest));
        Files.writeString(dir.resolve("manifest.sha256"),ArchiveStore.digest(list).sha256());
        return id;
    }

    @Test void keepsLatestPerDayAndWeekAndPinned() throws Exception {
        var root=temp.resolve("archive");
        ArchiveStore.init(root);
        var pinned=batch(root,"2024-01-01T00:00:00Z");
        var week=batch(root,"2024-03-03T00:00:00Z");
        batch(root,"2024-03-04T00:00:00Z");
        var yesterday=batch(root,"2024-03-06T12:00:00Z");
        batch(root,"2024-03-06T17:00:00Z");
        var today=batch(root,"2024-03-07T01:00:00Z");
        try(var store=new ArchiveStore(root)){
            store.pin(pinned,true);
            assertEquals(2,store.prune(2,2,ZoneId.of("Asia/Shanghai")));
            assertEquals(List.of(today,yesterday,week,pinned),store.list().stream().map(ArchiveStore.Batch::id).toList());
        }
    }

    @Test void damagedLatestMustNotPruneOlderBatch() throws Exception {
        var root=temp.resolve("archive");
        ArchiveStore.init(root);
        var first=batch(root,"2024-01-01T00:00:00Z");
        var last=batch(root,"2024-01-01T01:00:00Z");
        try(var store=new ArchiveStore(root)){
            Files.writeString(store.dump(last),"damaged");
            var bad=assertThrows(ArchiveStore.IntegrityException.class,()->store.prune(1,1,ZoneOffset.UTC));
            assertTrue(BackupController.ioFailure(bad).contains("摘要"));
            Files.delete(store.dump(last));
            var missing=assertThrows(NoSuchFileException.class,()->store.prune(1,1,ZoneOffset.UTC));
            assertTrue(BackupController.ioFailure(missing).contains("缺失"));
            store.verify(first,(phase,n,total,bytes)->{});
        }
    }

    @Test void diskCapacityBoundary() {
        assertDoesNotThrow(()->ArchiveStore.requireSpace(1024,1024));
        var full=assertThrows(ArchiveStore.InsufficientSpaceException.class,()->ArchiveStore.requireSpace(1023,1024));
        assertTrue(BackupController.ioFailure(full).contains("空间不足"));
    }
}
