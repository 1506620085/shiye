package cn.shiye.migration;

import cn.shiye.catalog.CategoryController;
import cn.shiye.catalog.ItemController;
import cn.shiye.http.Problem;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import static cn.shiye.migration.Migration.*;

@Service
public class MigrationCatalog {
    private final JdbcClient db;
    private final ItemController items;
    private final Clock clock;
    public MigrationCatalog(JdbcClient db,ItemController items,Clock clock) {
        this.db=db;
        this.items=items;
        this.clock=clock;
    }
    public record Category(UUID id,String name,String icon) {}
    public record Target(UUID id,long version) {}

    private static String normalized(String name) {
        return Normalizer.normalize(name.strip(),Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }
    Optional<Category> category(String name) {
        return db.sql("SELECT id,name,icon_key AS icon FROM categories WHERE normalized_name=?")
                .param(normalized(name)).query(Category.class).optional();
    }
    private static boolean valid(String value,int length) {
        return value!=null&&value.length()<=length&&value.indexOf('\0')<0;
    }
    String invalid(Entry e) {
        if (!e.errors().isEmpty()) return String.join("；",e.errors());
        if (!valid(e.category(),32)||normalized(e.category()).isBlank()||e.icon()==null||
                !CategoryController.ICONS.contains(e.icon())) return "分类名称或图标无效";
        if (e.categoryOnly()) return e.all().isEmpty()?null:"分类不能携带附件";
        if (!valid(e.name(),64)||e.name().isBlank()||!valid(e.brand(),48)||!valid(e.model(),64)) return "名称、品牌或型号无效";
        if (e.priceFen()!=null&&(e.priceFen()<0||e.priceFen()>999999999999L)) return "金额超出范围";
        var today=LocalDate.now(clock);
        for(LocalDate date:new LocalDate[]{e.purchasedOn(),e.warrantyUntil(),e.retiredOn()})
            if(date!=null&&(date.getYear()<1||date.getYear()>9999))return "年份必须在 0001 至 9999 之间";
        if (e.purchasedOn()!=null&&(e.purchasedOn().isAfter(today)||
                e.warrantyUntil()!=null&&e.warrantyUntil().isBefore(e.purchasedOn())||
                e.retiredOn()!=null&&e.retiredOn().isBefore(e.purchasedOn()))) return "购买、退役和保修日期顺序错误";
        if (e.retiredOn()!=null&&e.retiredOn().isAfter(today)||
                e.retireReason()!=null&&(e.retiredOn()==null||!valid(e.retireReason(),64))) return "退役信息无效";
        if (e.seen()<0||e.seen()>clock.millis()+86400000L||e.added()<0||e.added()>clock.millis()+86400000L)
            return "时间戳无效";
        if (e.files().isEmpty()||e.files().size()>200) return "需要 1 到 200 份真实资料";
        if (e.cover()!=null&&!"photo".equals(e.cover().kind())) return "自选封面必须是照片";
        for (Part p:e.all()) {
            if (!valid(p.name(),255)||p.name().isBlank()||p.name().matches(".*[/\\\\].*")
                    ||p.name().chars().anyMatch(Character::isISOControl)||p.size()<1||p.size()>2147483648L
                    ||p.digest()==null||!p.digest().matches("[0-9a-f]{64}")) return "文件名、大小或摘要不符合要求";
            String name=p.name().toLowerCase(Locale.ROOT);
            String kind=name.matches(".+\\.(jpg|jpeg|webp|png)")?"photo":name.matches(".+\\.pdf")?"pdf":
                    name.matches(".+\\.(mp4|webm)")?"video":null;
            if (kind==null||!kind.equals(p.kind())) return "格式不受支持 · "+p.name();
        }
        return null;
    }

    List<Target> candidates(Entry e) {
        return db.sql("""
                SELECT id,version FROM items WHERE deleted_at IS NULL AND
                  lower(name)=lower(?) AND lower(brand)=lower(?) AND lower(model)=lower(?) ORDER BY id LIMIT 2
                """).params(e.name(),e.brand(),e.model()).query(Target.class).list();
    }

    private List<Part> actualParts(UUID id) {
        return db.sql("""
                SELECT a.original_name AS name,a.kind,a.size_bytes AS size,a.digest
                FROM item_files f JOIN assets a ON f.asset_id=a.id WHERE f.item_id=? ORDER BY f.position
                """).param(id).query(Part.class).list();
    }
    private Optional<Part> part(UUID id,boolean ready) {
        return db.sql("""
                SELECT original_name AS name,kind,size_bytes AS size,digest FROM assets
                WHERE id=? AND state=? AND integrity_issue IS NULL
                """).params(id,ready?"ready":"attached").query(Part.class).optional();
    }
    private List<String> differences(Entry e,ItemController.Item i,List<Part> files,Part cover,boolean activity) {
        var diff=new ArrayList<String>();
        if (!i.name().equals(e.name())||!i.brand().equals(e.brand())||!i.model().equals(e.model())) diff.add("名称、品牌或型号不同");
        if (!Objects.equals(i.priceFen(),e.priceFen())||!Objects.equals(i.purchasedOn(),e.purchasedOn())||
            !Objects.equals(i.warrantyUntil(),e.warrantyUntil())||!Objects.equals(i.retiredOn(),e.retiredOn())||
            !Objects.equals(i.retireReason(),e.retireReason())) diff.add("购买、保修或退役信息不同");
        var cat=category(e.category());
        if (cat.isEmpty()||!cat.get().id().equals(i.categoryId())) diff.add("分类不同");
        if (files.size()!=e.files().size()) diff.add("附件数量不同");
        for(int n=0;n<Math.min(files.size(),e.files().size());n++)
            if(!files.get(n).equals(e.files().get(n)))diff.add("附件 "+(n+1)+" 的页序、名称、格式、长度或摘要不同");
        if(i.customCover()!=(e.cover()!=null)||!Objects.equals(e.cover(),cover))diff.add("自选封面不同");
        if(activity) {
            if(e.favorite()&&!i.favorite())diff.add("收藏状态缺失");
            if(e.seen()>0&&(i.lastViewedAt()==null||i.lastViewedAt().toInstant().toEpochMilli()<e.seen()))diff.add("最近查看时间较早");
        }
        return diff;
    }
    private Part cover(ItemController.Item item) {
        return item.customCover()?part(item.coverAssetId(),false).orElse(null):null;
    }
    boolean identical(Entry e,UUID id) {
        var item=items.detail(id).item();
        if(db.sql("""
                SELECT EXISTS(SELECT 1 FROM assets WHERE integrity_issue IS NOT NULL AND
                 (id IN (SELECT asset_id FROM item_files WHERE item_id=?) OR id=?))
                """).params(id,item.coverAssetId()).query(Boolean.class).single())return false;
        return differences(e,item,actualParts(id),cover(item),false).isEmpty();
    }

    UUID ensureCategory(UUID batch,Entry e) {
        var prior=category(e.category());
        if (prior.isPresent())return prior.get().id();
        UUID id=UUID.randomUUID();
        db.sql("INSERT INTO categories(id,name,normalized_name,icon_key) VALUES(?,?,?,?)")
          .params(id,e.category(),normalized(e.category()),e.icon()).update();
        db.sql("INSERT INTO import_categories(batch_id,category_id,name) VALUES(?,?,?)")
          .params(batch,id,e.category()).update();
        return id;
    }
    UUID create(UUID batch,Plan plan) {
        var e=plan.entry();
        var expected=e.all();
        for(int n=0;n<expected.size();n++) {
            var p=part(plan.uploads().get(n),true);
            if(p.isEmpty()||!p.get().equals(expected.get(n)))
                throw Problem.conflict("原件未就绪或摘要不一致 · "+expected.get(n).name());
        }
        UUID category=ensureCategory(batch,e);
        UUID id=UUID.randomUUID();
        var draft=new ItemController.Draft(id,category,e.name(),e.brand(),e.model(),e.priceFen(),
                e.purchasedOn(),e.warrantyUntil(),e.retiredOn(),e.retireReason(),
                e.cover()==null?null:plan.uploads().getLast(),plan.uploads().subList(0,e.files().size()));
        items.create(draft);
        if(e.added()>0)db.sql("UPDATE items SET created_at=? WHERE id=?")
                .params(Instant.ofEpochMilli(e.added()).atOffset(ZoneOffset.UTC),id).update();
        return id;
    }
    UUID merge(Plan plan) {
        var choice=plan.choice();
        long version=db.sql("SELECT version FROM items WHERE id=? AND deleted_at IS NULL FOR UPDATE")
                .param(choice.target()).query(Long.class).optional().orElseThrow(()->Problem.conflict("合并目标已不存在"));
        if (!Objects.equals(version,choice.version())||!identical(plan.entry(),choice.target()))
            throw Problem.conflict("合并目标已更改，请重新预演");
        return choice.target();
    }
    void activity(UUID id,Entry e) {
        OffsetDateTime seen=e.seen()==0?null:Instant.ofEpochMilli(e.seen()).atOffset(ZoneOffset.UTC);
        db.sql("""
                INSERT INTO item_activity(item_id,favorite,last_viewed_at) VALUES(?,?,?)
                ON CONFLICT(item_id) DO UPDATE SET favorite=item_activity.favorite OR excluded.favorite,
                   last_viewed_at=greatest(item_activity.last_viewed_at,excluded.last_viewed_at)
                """).params(id,e.favorite(),seen).update();
    }

    Difference audit(Line line) {
        var e=line.plan().entry();
        long expected=e.all().stream().mapToLong(Part::size).sum();
        var diff=new ArrayList<String>();
        var category=category(e.category());
        if(category.isEmpty())diff.add("未找到目标分类");
        else if(!category.get().icon().equals(e.icon()))diff.add("沿用正式库分类图标");
        int count=0;
        long bytes=0;
        String actualCategory=category.map(Category::name).orElse(null);
        boolean actualItem=false;
        if(!e.categoryOnly()){
            var active=db.sql("SELECT EXISTS(SELECT 1 FROM items WHERE id=? AND deleted_at IS NULL)")
                .param(line.itemId()).query(Boolean.class).single();
            if(!active){
                actualCategory=null;
                diff.add("目标物品已删除或进入回收站");
            }
            else {
                var item=items.detail(line.itemId()).item();
                actualItem=true;
                actualCategory=db.sql("SELECT name FROM categories WHERE id=?").param(item.categoryId())
                        .query(String.class).single();
                var files=actualParts(item.id());
                var cover=cover(item);
                count=files.size()+(cover==null?0:1);
                bytes=files.stream().mapToLong(Part::size).sum()+(cover==null?0:cover.size());
                diff.addAll(differences(e,item,files,cover,true));
                if(!item.customCover()){
                    var first=db.sql("SELECT asset_id FROM item_files WHERE item_id=? AND kind='photo' ORDER BY position LIMIT 1")
                        .param(item.id()).query(UUID.class).optional().orElse(null);
                    if(!Objects.equals(item.coverAssetId(),first))diff.add("自动封面不同");
                }
                if(db.sql("""
                    SELECT EXISTS(SELECT 1 FROM assets WHERE integrity_issue IS NOT NULL AND
                      (id IN (SELECT asset_id FROM item_files WHERE item_id=?) OR id=?))
                    """).params(item.id(),item.coverAssetId()).query(Boolean.class).single())diff.add("原件有尚未处理的完整性异常");
            }
        }
        return new Difference(line.seq(),e.category(),actualCategory,!e.categoryOnly(),actualItem,
                expected,bytes,e.all().size(),count,diff);
    }
}
