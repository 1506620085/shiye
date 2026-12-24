package cn.shiye.migration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;

public final class Migration {
    private Migration() {}

    public record Part(String name,String kind,long size,String digest) {}
    public record Entry(@NotBlank @Size(max=80) String key,boolean categoryOnly,boolean sample,
                        String name,String brand,String model,String category,String icon,
                        @tools.jackson.databind.annotation.JsonDeserialize(using=cn.shiye.catalog.ItemController.PriceFen.class)
                        Long priceFen,LocalDate purchasedOn,LocalDate warrantyUntil,LocalDate retiredOn,
                        String retireReason,boolean favorite,long seen,long added,
                        @NotNull @Size(max=201) List<@NotNull Part> files,Part cover,
                        @NotNull @Size(max=100) List<@NotNull @Size(max=500) String> errors,
                        @NotNull @Size(max=100) List<@NotNull @Size(max=500) String> notes) {
        public List<Part> all() {
            List<Part> result=new ArrayList<>(files);
            if (cover!=null) result.add(cover);
            return result;
        }
    }
    public record Manifest(@NotNull UUID id,@NotNull UUID sourceId,@NotBlank @Size(max=60) String source,
                           @PositiveOrZero int skipped,@NotEmpty @Size(max=10000) List<@NotNull @Valid Entry> rows) {}
    public record Decision(String action,String status,UUID target,Long version) {}
    public record Start(@NotNull @Valid Manifest manifest,@NotNull List<@NotNull Decision> choices) {}
    public record Preview(int seq,String status,String message,UUID target,Long version) {}
    public record Plan(Entry entry,Decision choice,List<UUID> uploads,String note) {}
    public record Batch(UUID id,UUID sourceId,String sourceName,String manifestHash,int skippedSamples,
                        OffsetDateTime startedAt,OffsetDateTime rolledBackAt) {}
    public record Saved(int seq,String plan,String state,UUID itemId,String message) {}
    public record Line(int seq,Plan plan,String state,UUID itemId,String message) {}
    public record CategoryLog(UUID categoryId,String name,String result) {}
    public record Report(Batch batch,List<Line> rows,List<CategoryLog> categories) {}
    public record Failure(@NotBlank @Size(max=500) String message) {}
    public record Summary(UUID id,String sourceName,OffsetDateTime startedAt,OffsetDateTime rolledBackAt,
                          long total,long applied,long failed,long pending) {}
    public record Difference(int seq,String category,String actualCategory,boolean expectedItem,boolean actualItem,
                             long expectedBytes,long actualBytes,
                             int expectedFiles,int actualFiles,List<String> differences) {}
}
