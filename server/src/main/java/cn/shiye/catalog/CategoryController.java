package cn.shiye.catalog;

import cn.shiye.http.Problem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.text.Normalizer;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {
    public static final List<String> ICONS = List.of(
            "Folder","CookingPot","WashingMachine","Camera","Headphones","Wrench","Box",
            "Coffee","Refrigerator","Microwave","Fan","AirVent","Lightbulb","Plug",
            "Tv","Laptop","Smartphone","Printer","Gamepad2","Watch","Volume2",
            "House","Sofa","Shirt","Scissors","Hammer","Car","Bike",
            "HeartPulse","Baby","PawPrint","Flower2","BookOpen","Package","Star");

    public record Category(UUID id, String name, String icon, long version, long count) {}
    public record Input(@NotBlank @Size(max=32) String name, @NotBlank String icon, Long version) {
        String normalized() {
            if (!ICONS.contains(icon)) throw Problem.invalid("请选择有效分类图标");
            return Normalizer.normalize(name.strip(), Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        }
    }

    private final JdbcClient db;
    public CategoryController(JdbcClient db) { this.db = db; }

    private static final String QUERY = """
            SELECT c.id,c.name,c.icon_key AS icon,c.version,
                   count(i.id) FILTER (WHERE i.deleted_at IS NULL) AS count
              FROM categories c LEFT JOIN items i ON i.category_id=c.id
            """;

    @GetMapping
    public List<Category> all() {
        return db.sql(QUERY+" GROUP BY c.id ORDER BY c.created_at,c.id").query(Category.class).list();
    }

    private Category get(UUID id) {
        return db.sql(QUERY+" WHERE c.id=? GROUP BY c.id").param(id).query(Category.class).optional()
                .orElseThrow(() -> Problem.missing("分类不存在"));
    }

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Category create(@Valid @RequestBody Input input) {
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO categories(id,name,normalized_name,icon_key) VALUES(?,?,?,?)")
                .params(id, input.name.strip(), input.normalized(), input.icon).update();
        return get(id);
    }

    @PatchMapping("/{id}")
    @Transactional
    public Category update(@PathVariable UUID id, @Valid @RequestBody Input input) {
        if (input.version == null) throw Problem.invalid("缺少分类版本");
        int rows = db.sql("""
                UPDATE categories SET name=?,normalized_name=?,icon_key=?,version=version+1
                WHERE id=? AND version=?
                """).params(input.name.strip(), input.normalized(), input.icon, id, input.version).update();
        if (rows == 0) throw Problem.conflict("分类已变更，请刷新后再试");
        return get(id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID id, @RequestParam long version) {
        // 串行化分类删除，避免两个设备同时移除最后两个分类。
        db.sql("LOCK TABLE categories IN SHARE ROW EXCLUSIVE MODE").update();
        if (db.sql("SELECT count(*) FROM categories").query(Long.class).single() <= 1)
            throw Problem.conflict("至少保留一个分类");
        if (db.sql("SELECT EXISTS(SELECT 1 FROM items WHERE category_id=?)").param(id).query(Boolean.class).single())
            throw Problem.conflict("分类中仍有物品，请同时检查回收站");
        if (db.sql("DELETE FROM categories WHERE id=? AND version=?").params(id,version).update() == 0)
            throw Problem.conflict("分类已变更，请刷新后再试");
    }
}
