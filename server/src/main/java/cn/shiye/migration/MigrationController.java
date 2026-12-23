package cn.shiye.migration;

import cn.shiye.http.Problem;
import jakarta.validation.Valid;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import static cn.shiye.migration.Migration.*;

@RestController
@RequestMapping("/api/v1/migrations")
public class MigrationController {
    private final MigrationCatalog catalog;
    private final JdbcClient db;
    private final ObjectMapper mapper;
    private static final String CLAIMED="('created','merged','category','protected','reverted')";
    public MigrationController(MigrationCatalog catalog,JdbcClient db,ObjectMapper mapper){
        this.catalog=catalog;
        this.db=db;
        this.mapper=mapper;
    }
    private String fingerprint(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(value)));
        }catch(NoSuchAlgorithmException unavailable){throw new IllegalStateException(unavailable);}
    }
    private Optional<String> known(UUID source,String key){
        return db.sql("SELECT fingerprint FROM import_rows WHERE source_id=? AND source_key=? AND state IN "+CLAIMED)
                 .params(source,key).query(String.class).optional();
    }
    private Preview review(Manifest m,int seq,boolean repeated,boolean collision){
        var e=m.rows().get(seq);
        if(repeated)return new Preview(seq,"invalid","清单内来源编号重复",null,null);
        var reason=catalog.invalid(e);
        if(reason!=null){
            boolean missing=e.errors().stream().anyMatch(v->v.contains("缺失")||v.contains("缺少")||v.contains("分卷"))
                    ||!e.categoryOnly()&&e.files().isEmpty();
            return new Preview(seq,missing?"missing":"invalid",reason,null,null);
        }
        var prior=known(m.sourceId(),e.key());
        if(prior.isPresent()){
            boolean same=prior.get().equals(fingerprint(e));
            return new Preview(seq,same?"duplicate":"changed",same?"已处理过此来源，请同时查看回收站":"同一来源内容已变化，请在正式库中核对后编辑",null,null);
        }
        var category=catalog.category(e.category());
        if(e.categoryOnly()&&category.isPresent())return new Preview(seq,"duplicate","分类已存在，保留正式库图标",null,null);
        boolean changedIcon=category.isPresent()&&!category.get().icon().equals(e.icon());
        String note=changedIcon?"沿用已有分类图标。":"";
        if(!e.categoryOnly()){
            var targets=catalog.candidates(e);
            if(targets.size()==1&&catalog.identical(e,targets.getFirst().id())){
                var t=targets.getFirst();
                return new Preview(seq,"match",note+"内容相同，可合并收藏和查看时间",t.id(),t.version());
            }
            if(!targets.isEmpty()||collision)
                return new Preview(seq,"conflict",note+"同名同型号，请确认是否另建物品",null,null);
        }
        if(e.sample()||!e.notes().isEmpty()||changedIcon)
            return new Preview(seq,"review",note+(e.sample()?"改过的演示物品，需单独确认":"请确认后再新增"),null,null);
        return new Preview(seq,"new",category.isEmpty()?"将新建分类":"将使用已有分类",null,null);
    }

    @PostMapping("/preview")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Preview> preview(@RequestBody @Valid Manifest m){
        var keys=new HashMap<String,Integer>();
        var names=new HashMap<List<String>,Integer>();
        var identities=new ArrayList<List<String>>();
        for(Entry e:m.rows()){
            keys.merge(e.key(),1,Integer::sum);
            var identity=Arrays.asList(e.name(),e.brand(),e.model()).stream()
                    .map(v->Objects.toString(v,"").strip().toLowerCase(Locale.ROOT)).toList();
            identities.add(identity);
            if(!e.categoryOnly())names.merge(identity,1,Integer::sum);
        }
        List<Preview> result=new ArrayList<>();
        for(int n=0;n<m.rows().size();n++)
            result.add(review(m,n,keys.get(m.rows().get(n).key())>1,names.getOrDefault(identities.get(n),0)>1));
        return result;
    }

    @PostMapping
    @Transactional
    public Report begin(@Valid @RequestBody Start request) {
        var m=request.manifest();
        if(request.choices().size()!=m.rows().size())throw Problem.invalid("请逐项确认范围");
        if(request.choices().stream().allMatch(d->"skip".equals(d.action())))throw Problem.invalid("请选择要导入的物品或分类");
        String hash=fingerprint(m);
        int inserted=db.sql("""
                INSERT INTO import_batches(id,source_id,source_name,manifest_hash,skipped_samples)
                VALUES(?,?,?,?,?) ON CONFLICT DO NOTHING
                """).params(m.id(),m.sourceId(),m.source(),hash,m.skipped()).update();
        if(inserted==0){
            var prior=report(m.id());
            if(!prior.batch().manifestHash().equals(hash))throw Problem.conflict("批次清单已变化，请重新导出");
            return prior;
        }
        for(var p:preview(m)){
            var e=m.rows().get(p.seq());
            var d=request.choices().get(p.seq());
            boolean skip="skip".equals(d.action());
            boolean merge="merge".equals(d.action());
            if(!skip){
                if(!p.status().equals(d.status()))throw Problem.conflict("预演结果已变化，请重新预演");
                if(merge){
                    if(!"match".equals(p.status())||!Objects.equals(p.target(),d.target())||!Objects.equals(p.version(),d.version()))
                        throw Problem.conflict("合并目标已变更");
                }else if(!"create".equals(d.action())||!Set.of("new","review","conflict","match").contains(p.status()))
                    throw Problem.invalid("所选记录不允许执行此操作");
            }
            var uploads=new ArrayList<UUID>();
            if(!skip&&!merge)for(Part part:e.all())uploads.add(UUID.randomUUID());
            var plan=new Plan(e,d,uploads,p.message());
            db.sql("""
                    INSERT INTO import_rows(batch_id,seq,source_id,source_key,fingerprint,plan,state,message)
                    VALUES(?,?,?,?,?,?,?,?)
                    """).params(m.id(),p.seq(),m.sourceId(),e.key(),fingerprint(e),mapper.writeValueAsString(plan),
                        skip?"skipped":"pending",skip?p.message():"").update();
        }
        return report(m.id());
    }

    @GetMapping
    public List<Summary> history(){
        return db.sql("""
                SELECT b.id,b.source_name,b.started_at,b.rolled_back_at,count(*) AS total,
                  count(*) FILTER(WHERE r.state IN ('created','merged','category','protected')) AS applied,
                  count(*) FILTER(WHERE r.state='failed') AS failed,
                  count(*) FILTER(WHERE r.state='pending') AS pending
                FROM import_batches b JOIN import_rows r ON b.id=r.batch_id
                GROUP BY b.id ORDER BY b.started_at DESC
                """).query(Summary.class).list();
    }
    private Batch batch(UUID id,boolean lock){
        return db.sql("SELECT * FROM import_batches WHERE id=?"+(lock?" FOR UPDATE":""))
                .param(id).query(Batch.class).optional().orElseThrow(()->Problem.missing("未找到迁移批次"));
    }
    private Line decode(Saved saved){
        return new Line(saved.seq(),mapper.readValue(saved.plan(),Plan.class),saved.state(),saved.itemId(),saved.message());
    }
    private Line line(UUID id,int seq){
        return db.sql("SELECT seq,plan,state,item_id,message FROM import_rows WHERE batch_id=? AND seq=?")
                .params(id,seq).query(Saved.class).optional().map(this::decode)
                .orElseThrow(()->Problem.missing("未找到迁移记录"));
    }
    @GetMapping("/{id}")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Report report(@PathVariable UUID id){
        var b=batch(id,false);
        var rows=db.sql("SELECT seq,plan,state,item_id,message FROM import_rows WHERE batch_id=? ORDER BY seq")
                .param(id).query(Saved.class).list().stream().map(this::decode).toList();
        var categories=db.sql("SELECT category_id,name,result FROM import_categories WHERE batch_id=? ORDER BY name")
                .param(id).query(CategoryLog.class).list();
        return new Report(b,rows,categories);
    }
    private void set(UUID id,int seq,String state,UUID item,String message){
        db.sql("UPDATE import_rows SET state=?,item_id=?,message=?,updated_at=now() WHERE batch_id=? AND seq=?")
            .params(state,item,message,id,seq).update();
    }

    @PostMapping("/{id}/rows/{seq}")
    @Transactional
    public Line apply(@PathVariable UUID id,@PathVariable int seq){
        var b=batch(id,true);
        if(b.rolledBackAt()!=null)throw Problem.conflict("该批次已回退");
        var row=line(id,seq);
        if(!Set.of("pending","failed").contains(row.state()))return row;
        var plan=row.plan();
        var e=plan.entry();
        if(known(b.sourceId(),e.key()).isPresent())throw Problem.conflict("该来源已由其他批次处理");
        // 同名记录的迁移事务共用事务级锁，独立物品可并行。上传阶段不持有数据库锁。
        db.sql("SELECT 1 FROM pg_advisory_xact_lock(736310,hashtext(lower(?)))")
                .param(e.categoryOnly()?e.category():e.name()).query(Integer.class).single();
        if(e.categoryOnly()){
            catalog.ensureCategory(id,e);
            set(id,seq,"category",null,"分类已就绪");
        }else{
            boolean merge="merge".equals(plan.choice().action());
            if(!merge&&!Set.of("conflict","match").contains(plan.choice().status())&&!catalog.candidates(e).isEmpty())
                throw Problem.conflict("预演后出现同名同型号物品，请重新导出并预演");
            UUID item=merge?catalog.merge(plan):catalog.create(id,plan);
            catalog.activity(item,e);
            set(id,seq,merge?"merged":"created",item,merge?"仅合并收藏与最近查看":"物品与附件已写入");
        }
        return line(id,seq);
    }
    @PostMapping("/{id}/rows/{seq}/failure")
    @Transactional
    public Line failure(@PathVariable UUID id,@PathVariable int seq,@Valid @RequestBody Failure failure){
        batch(id,true);
        var current=line(id,seq);
        if(Set.of("pending","failed").contains(current.state()))set(id,seq,"failed",null,failure.message());
        return line(id,seq);
    }

    @GetMapping("/{id}/differences")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Difference> differences(@PathVariable UUID id){
        return report(id).rows().stream().filter(row->Set.of("created","category","merged","protected").contains(row.state()))
                .map(catalog::audit).toList();
    }

    @PostMapping("/{id}/rollback")
    @Transactional
    public Report rollback(@PathVariable UUID id){
        var b=batch(id,true);
        if(b.rolledBackAt()!=null)return report(id);
        var original=report(id);
        for(var row:original.rows()){
            if(Set.of("failed","pending").contains(row.state())){
                set(id,row.seq(),"cancelled",null,"已取消，未绑定上传按过期策略处理");
            }else if("created".equals(row.state())){
                int moved=db.sql("""
                        UPDATE items i SET deleted_at=now(),version=version+1
                        WHERE i.id=? AND i.version=1 AND i.deleted_at IS NULL
                        AND NOT EXISTS(SELECT 1 FROM import_rows r WHERE r.item_id=i.id AND r.state='merged')
                        """).param(row.itemId()).update();
                set(id,row.seq(),moved==1?"reverted":"protected",row.itemId(),
                    moved==1?"已移入回收站":"已变更、移除或被其他批次合并，保留现状");
            }
        }
        db.sql("LOCK TABLE categories IN SHARE ROW EXCLUSIVE MODE").update();
        for(var c:original.categories()){
            int removed=db.sql("""
                    DELETE FROM categories WHERE id=? AND version=1
                      AND NOT EXISTS (SELECT 1 FROM items WHERE category_id=?)
                      AND (SELECT count(*) FROM categories)>1
                    """).params(c.categoryId(),c.categoryId()).update();
            db.sql("UPDATE import_categories SET result=? WHERE batch_id=? AND category_id=?")
                .params(removed==1?"removed":"kept",id,c.categoryId()).update();
        }
        db.sql("""
                UPDATE import_rows SET state='cancelled',message='分类处理结果见分类清单',updated_at=now()
                WHERE batch_id=? AND state='category'
                """).param(id).update();
        db.sql("UPDATE import_batches SET rolled_back_at=now() WHERE id=?").param(id).update();
        return report(id);
    }
}
