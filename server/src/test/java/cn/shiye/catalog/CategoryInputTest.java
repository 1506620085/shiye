package cn.shiye.catalog;

import cn.shiye.http.Problem;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CategoryInputTest {
    @Test void duplicateKeyNormalizesCaseWhitespaceAndWidth() {
        var input=new CategoryController.Input("  Ｃｏｆｆｅｅ机  ","Coffee",null);
        assertEquals("coffee机",input.normalized());
    }

    @Test void rejectsUnknownIcon() {
        var input=new CategoryController.Input("咖啡机","Invalid",1L);
        assertThrows(Problem.class,input::normalized);
    }
}
