package cn.shiye.catalog;

import cn.shiye.http.Problem;
import jakarta.validation.Validator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Isolation;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import java.time.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/items")
public class ItemController {
    private final JdbcClient db;
    private final Clock clock;
    private final ObjectMapper mapper;
    private final Validator validator;

    public ItemController(JdbcClient db, Clock clock, ObjectMapper mapper, Validator validator) {
        this.db = db;
        this.clock = clock;
        this.mapper = mapper;
        this.validator = validator;
    }

    // 禁止将小数分静默截断为整数。新建与编辑都经由 Draft 解析。
    public static final class PriceFen extends ValueDeserializer<Long> {
        @Override public Long deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT))
                return context.reportInputMismatch(Long.class, "金额必须为整数分");
            return parser.getLongValue();
        }
    }

    public record Draft(@NotNull UUID id, @NotNull UUID categoryId,
                        @NotBlank @Size(max=64) String name,
                        @NotNull @Size(max=48) String brand, @NotNull @Size(max=64) String model,
                        @JsonDeserialize(using=PriceFen.class) @PositiveOrZero @Max(999999999999L) Long priceFen,
                        LocalDate purchasedOn, LocalDate warrantyUntil,
                        LocalDate retiredOn, @Size(max=64) String retireReason,
                        UUID coverAssetId, @NotEmpty @Size(max=200) List<@NotNull UUID> files) {}

    public record Item(UUID id, UUID categoryId, String name, String brand, String model,
                       Long priceFen, LocalDate purchasedOn, LocalDate warrantyUntil,
                       LocalDate retiredOn, String retireReason, UUID coverAssetId,
                       boolean favorite, long version, long pdf, long photo, long video,
                       boolean customCover, OffsetDateTime deletedAt, OffsetDateTime createdAt,
                       OffsetDateTime lastViewedAt) {}
    public record FileInfo(UUID id, String kind, String name, long size) {}
    public record Detail(Item item, List<FileInfo> files) {}
    public record Page(List<Item> items, long total, String nextCursor) {}
    public record Favorite(@NotNull Boolean value) {}
    public record Retirement(@Positive long version, LocalDate retiredOn, @Size(max=64) String retireReason) {}
    public record Version(@Positive long version) {}

    private static final String COLUMNS = """
            SELECT i.id, i.category_id, i.name, i.brand, i.model, i.price_fen, i.purchased_on,
                   i.warranty_until, i.retired_on, i.retire_reason, i.version, i.deleted_at,
                   i.created_at,v.last_viewed_at,
                   (i.cover_asset_id IS NOT NULL) AS custom_cover,
                   coalesce(v.favorite,false) AS favorite,
                   coalesce(i.cover_asset_id,(SELECT asset_id FROM item_files
                     WHERE item_id=i.id AND kind='photo' ORDER BY position LIMIT 1)) AS cover_asset_id,
                   (SELECT count(*) FROM item_files WHERE item_id=i.id AND kind='pdf') AS pdf,
                   (SELECT count(*) FROM item_files WHERE item_id=i.id AND kind='photo') AS photo,
                   (SELECT count(*) FROM item_files WHERE item_id=i.id AND kind='video') AS video
            """;
    private static final String JOIN = """
             FROM items i JOIN categories c ON i.category_id=c.id
             LEFT JOIN item_activity v ON v.item_id=i.id
            """;
    private static final String FROM = JOIN+" WHERE i.deleted_at IS NULL";

    // 游标保存排序边界。即使上一页的最后一条被删除，也可继续翻页。
    private static String cursor(Item last,String sort,String scope) {
        String value=switch(sort) {
            case "seen" -> Objects.toString(last.lastViewedAt,"");
            case "name" -> last.name;
            default -> ("trash".equals(scope)?last.deletedAt:last.createdAt).toString();
        };
        String token=sort+"|"+scope+"|"+last.id+"|"+value;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token.getBytes(StandardCharsets.UTF_8));
    }

    private static void seek(String token,String sort,String scope,StringBuilder where,Map<String,Object> params) {
        try {
            if (token.length()>1024) throw new IllegalArgumentException();
            String[] parts=new String(Base64.getUrlDecoder().decode(token),StandardCharsets.UTF_8).split("[|]",4);
            if (parts.length!=4 || !sort.equals(parts[0]) || !scope.equals(parts[1])) throw new IllegalArgumentException();
            params.put("afterId",UUID.fromString(parts[2]));
            if ("name".equals(sort)) {
                params.put("boundary",parts[3]);
                where.append(" AND (i.name>:boundary OR (i.name=:boundary AND i.id<:afterId))");
            } else if ("seen".equals(sort) && parts[3].isEmpty()) {
                where.append(" AND v.last_viewed_at IS NULL AND i.id<:afterId");
            } else {
                params.put("boundary",OffsetDateTime.parse(parts[3]));
                if ("seen".equals(sort)) {
                    where.append(" AND (v.last_viewed_at IS NULL OR (v.last_viewed_at,i.id)<(:boundary,:afterId))");
                } else {
                    where.append("trash".equals(scope)?" AND (i.deleted_at,i.id)":" AND (i.created_at,i.id)");
                    where.append("<(:boundary,:afterId)");
                }
            }
        } catch (IllegalArgumentException | DateTimeException malformed) {
            throw Problem.invalid("分页位置无效，请从第一页重新查询");
        }
    }

    @GetMapping
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page list(@RequestParam(defaultValue="") String q, @RequestParam(required=false) UUID category,
                     @RequestParam(defaultValue="all") String kind, @RequestParam(defaultValue="all") String scope,
                     @RequestParam(defaultValue="added") String sort, @RequestParam(defaultValue="0") int offset,
                     @RequestParam(defaultValue="24") int limit, @RequestParam(defaultValue="") String cursor) {
        if (limit<1 || limit>100 || offset<0 || q.length()>128) throw Problem.invalid("分页或搜索参数无效");
        if ((!cursor.isEmpty() && offset!=0) || !Set.of("added","seen","name").contains(sort)
                || !Set.of("all","fav","recent","trash").contains(scope)
                || !Set.of("all","pdf","photo","video").contains(kind)) throw Problem.invalid("筛选或分页条件无效");
        boolean trash = "trash".equals(scope);
        StringBuilder where = new StringBuilder(trash ? JOIN+" WHERE i.deleted_at IS NOT NULL" : FROM);
        Map<String,Object> params = new HashMap<>();
        if (category!=null) {
            where.append(" AND i.category_id=:category");
            params.put("category",category);
        }
        if (!kind.equals("all")) {
            where.append(" AND EXISTS(SELECT 1 FROM item_files WHERE item_id=i.id AND kind=:kind)");
            params.put("kind",kind);
        }
        if ("fav".equals(scope)) where.append(" AND v.favorite");
        if ("recent".equals(scope)) where.append(" AND v.last_viewed_at IS NOT NULL");
        int n=0;
        for (String term : q.strip().toLowerCase(Locale.ROOT).split("\\s+")) {
            String word = term.replace("-","").replace("_","");
            if (word.isEmpty()) continue;
            String key = "term"+n++;
            params.put(key,word);
            where.append("""
                     AND (strpos(regexp_replace(lower(concat_ws('|',i.name,i.brand,i.model,c.name)),
                             '[[:space:]_-]','','g'), :%1$s) > 0
                      OR EXISTS (SELECT 1 FROM item_files f JOIN assets a ON f.asset_id=a.id
                          WHERE f.item_id=i.id AND strpos(regexp_replace(lower(a.original_name),
                            '[[:space:]_-]','','g'), :%1$s)>0))
                    """.formatted(key));
        }
        String order = switch(sort) {
            case "seen" -> "v.last_viewed_at DESC NULLS LAST";
            case "name" -> "i.name";
            default -> trash ? "i.deleted_at DESC" : "i.created_at DESC";
        };
        long total = db.sql("SELECT count(*) "+where).params(params).query(Long.class).single();
        if (!cursor.isEmpty()) seek(cursor,sort,scope,where,params);
        var items = db.sql(COLUMNS+where+" ORDER BY "+order+",i.id DESC LIMIT :lim OFFSET :off")
                .params(params).param("lim",limit+1).param("off",offset).query(Item.class).list();
        if (items.size()<=limit) return new Page(items,total,null);
        return new Page(items.subList(0,limit),total,cursor(items.get(limit-1),sort,scope));
    }

    @GetMapping("/{id}")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Detail detail(@PathVariable UUID id) {
        Item item = db.sql(COLUMNS+FROM+" AND i.id=?").param(id).query(Item.class).optional()
                .orElseThrow(() -> Problem.missing("物品不存在或已删除"));
        var files = db.sql("""
                SELECT a.id,a.kind,a.original_name AS name,a.size_bytes AS size FROM item_files f
                JOIN assets a ON f.asset_id=a.id WHERE f.item_id=? ORDER BY f.position
                """).param(id).query(FileInfo.class).list();
        return new Detail(item,files);
    }

    void validateDraft(Draft draft) {
        var ids = new ArrayList<>(draft.files);
        if (draft.coverAssetId!=null) ids.add(draft.coverAssetId);
        if (new HashSet<>(ids).size()!=ids.size()) throw Problem.invalid("文件标识重复");
        LocalDate today = LocalDate.now(clock);
        for (LocalDate date : new LocalDate[]{draft.purchasedOn,draft.retiredOn,draft.warrantyUntil}) {
            if (date!=null && (date.getYear()<1 || date.getYear()>9999))
                throw Problem.invalid("年份必须在 0001 至 9999 之间");
        }
        if (draft.purchasedOn!=null && draft.purchasedOn.isAfter(today)
                || draft.retiredOn!=null && draft.retiredOn.isAfter(today)
                || draft.purchasedOn!=null && draft.retiredOn!=null && draft.retiredOn.isBefore(draft.purchasedOn)
                || draft.purchasedOn!=null && draft.warrantyUntil!=null && draft.warrantyUntil.isBefore(draft.purchasedOn))
            throw Problem.invalid("购买、保修或退役日期不符合要求");
        if (draft.retiredOn==null && draft.retireReason!=null)
            throw Problem.invalid("在役物品不能填写退役原因");
    }

    @PostMapping
    @Transactional
    public Detail create(@Valid @RequestBody Draft draft) {
        validateDraft(draft);
        // 客户端在首次保存前分配 UUID，响应丢失后使用同一 ID 重试。
        int inserted = db.sql("""
                INSERT INTO items(id,category_id,name,brand,model,price_fen,purchased_on,
                                  warranty_until,retired_on,retire_reason,cover_asset_id)
                VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO NOTHING
                """).params(draft.id,draft.categoryId,draft.name.strip(),draft.brand.strip(),draft.model.strip(),
                        draft.priceFen,draft.purchasedOn,draft.warrantyUntil,draft.retiredOn,
                        draft.retiredOn==null?null:draft.retireReason,draft.coverAssetId).update();
        if (inserted==0) {
            Detail saved = detail(draft.id);
            if (!saved.files.stream().map(FileInfo::id).toList().equals(draft.files))
                throw Problem.conflict("保存请求已处理，附件不一致，请刷新");
            return saved;
        }

        bindFiles(draft, null);
        return detail(draft.id);
    }

    private String claim(UUID id) {
        String kind = db.sql("UPDATE assets SET state='attached' WHERE id=? AND state='ready' RETURNING kind")
                .param(id).query(String.class).optional()
                .orElseThrow(() -> Problem.conflict("附件未就绪或已被使用，请重新上传"));
        db.sql("DELETE FROM uploads WHERE asset_id=?").param(id).update();
        return kind;
    }

    private void bindFiles(Draft draft, Detail before) {
        Map<UUID,String> known = new HashMap<>();
        UUID oldCover = null;
        if (before!=null) {
            for (FileInfo file : before.files) known.put(file.id,file.kind);
            if (before.item.customCover) oldCover=before.item.coverAssetId;
        }
        if (!Objects.equals(oldCover,draft.coverAssetId)) {
            if (draft.coverAssetId!=null && !"photo".equals(claim(draft.coverAssetId)))
                throw Problem.invalid("封面必须为图片");
            if (oldCover!=null) deferRemoval(oldCover);
        }
        if (before!=null && before.files.stream().map(FileInfo::id).toList().equals(draft.files)) return;

        // 只重建当前物品的顺序关系，已有附件不重新上传，也不接受其他物品的附件 ID。
        db.sql("DELETE FROM item_files WHERE item_id=?").param(draft.id).update();
        for (int i=0;i<draft.files.size();i++) {
            UUID asset=draft.files.get(i);
            String kind=known.remove(asset);
            if (kind==null) kind=claim(asset);
            db.sql("INSERT INTO item_files(item_id,asset_id,kind,position) VALUES(?,?,?,?)")
                    .params(draft.id,asset,kind,i).update();
        }
        known.keySet().forEach(this::deferRemoval);
    }

    private void deferRemoval(UUID asset) {
        db.sql("""
                INSERT INTO asset_cleanup(asset_id) VALUES(?)
                ON CONFLICT(asset_id) DO NOTHING
                """).param(asset).update();
    }

    private Detail lockActive(UUID id,long version) {
        long actual=db.sql("SELECT version FROM items WHERE id=? AND deleted_at IS NULL FOR UPDATE")
                .param(id).query(Long.class).optional()
                .orElseThrow(() -> Problem.missing("物品不存在或已移入回收站"));
        if (actual!=version) throw stale();
        return detail(id);
    }

    private Problem stale() {
        return new Problem(HttpStatus.CONFLICT,"STALE_ITEM","物品已在另一处更改，请先查看最新内容");
    }

    private static final Set<String> EDITABLE = Set.of("categoryId","name","brand","model","priceFen",
            "purchasedOn","warrantyUntil","retiredOn","retireReason","coverAssetId","files");

    @PatchMapping("/{id}")
    @Transactional
    public Detail edit(@PathVariable UUID id, @RequestBody Map<String,Object> patch) {
        if (!(patch.get("version") instanceof Number v) || !v.toString().matches("[1-9][0-9]{0,17}"))
            throw Problem.invalid("缺少有效物品版本");
        Detail old=lockActive(id,v.longValue());
        Item item=old.item;
        Map<String,Object> values=new HashMap<>();
        values.put("id",id);
        values.put("categoryId",item.categoryId);
        values.put("name",item.name);
        values.put("brand",item.brand);
        values.put("model",item.model);
        values.put("priceFen",item.priceFen);
        values.put("purchasedOn",item.purchasedOn);
        values.put("warrantyUntil",item.warrantyUntil);
        values.put("retiredOn",item.retiredOn);
        values.put("retireReason",item.retireReason);
        values.put("coverAssetId",item.customCover?item.coverAssetId:null);
        values.put("files",old.files.stream().map(FileInfo::id).toList());
        for (var entry:patch.entrySet()) {
            if ("version".equals(entry.getKey())) continue;
            if (!EDITABLE.contains(entry.getKey())) throw Problem.invalid("包含不可修改的字段");
            values.put(entry.getKey(),entry.getValue());
        }
        if (values.get("retiredOn")==null) values.put("retireReason",null);
        Draft next;
        try {
            next=mapper.convertValue(values,Draft.class);
        } catch (IllegalArgumentException | JacksonException invalid) {
            throw Problem.invalid("请检查日期、金额和附件编号");
        }
        if (!validator.validate(next).isEmpty()) throw Problem.invalid("请检查名称、分类和附件列表");
        validateDraft(next);
        int changed=db.sql("""
                UPDATE items SET name=?,category_id=?,brand=?,model=?,price_fen=?,purchased_on=?,
                  warranty_until=?,retired_on=?,retire_reason=?,cover_asset_id=?,version=version+1
                WHERE id=? AND version=? AND deleted_at IS NULL
                """).params(next.name.strip(),next.categoryId,next.brand.strip(),next.model.strip(),next.priceFen,
                        next.purchasedOn,next.warrantyUntil,next.retiredOn,next.retireReason,next.coverAssetId,
                        id,item.version).update();
        if (changed!=1) throw stale();
        bindFiles(next,old);
        return detail(id);
    }

    @PostMapping("/{id}/retire")
    @Transactional
    public Detail retire(@PathVariable UUID id, @Valid @RequestBody Retirement request) {
        Map<String,Object> fields=new HashMap<>();
        fields.put("version",request.version);
        fields.put("retiredOn",request.retiredOn==null?LocalDate.now(clock):request.retiredOn);
        fields.put("retireReason",request.retireReason);
        return edit(id,fields);
    }

    @PostMapping("/{id}/reactivate")
    @Transactional
    public Detail reactivate(@PathVariable UUID id, @Valid @RequestBody Version request) {
        Map<String,Object> fields=new HashMap<>();
        fields.put("version",request.version);
        fields.put("retiredOn",null);
        return edit(id,fields);
    }

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID id,@RequestParam long version) {
        if (db.sql("UPDATE items SET deleted_at=now(),version=version+1 WHERE id=? AND version=? AND deleted_at IS NULL")
                .params(id,version).update()!=1) throw stale();
    }

    @PostMapping("/{id}/restore")
    @Transactional
    public Detail restore(@PathVariable UUID id,@Valid @RequestBody Version request) {
        if (db.sql("UPDATE items SET deleted_at=NULL,version=version+1 WHERE id=? AND version=? AND deleted_at IS NOT NULL")
                .params(id,request.version).update()!=1) throw stale();
        return detail(id);
    }

    @PutMapping("/{id}/favorite")
    public void favorite(@PathVariable UUID id, @Valid @RequestBody Favorite request) {
        int updated = db.sql("""
                INSERT INTO item_activity(item_id,favorite)
                SELECT id,? FROM items WHERE id=? AND deleted_at IS NULL
                ON CONFLICT(item_id) DO UPDATE SET favorite=excluded.favorite
                """).params(request.value,id).update();
        if (updated==0) throw Problem.missing("物品不存在");
    }

    @PutMapping("/{id}/viewed")
    public void viewed(@PathVariable UUID id) {
        int updated = db.sql("""
                INSERT INTO item_activity(item_id,last_viewed_at)
                SELECT id,now() FROM items WHERE id=? AND deleted_at IS NULL
                ON CONFLICT(item_id) DO UPDATE SET last_viewed_at=excluded.last_viewed_at
                """).param(id).update();
        if (updated==0) throw Problem.missing("物品不存在");
    }
}
