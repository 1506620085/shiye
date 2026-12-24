package cn.shiye.catalog;

import cn.shiye.http.Problem;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.*;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ItemLifecycleTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final Clock clock = Clock.fixed(Instant.parse("2024-03-09T16:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private final ItemController controller = new ItemController(null,clock,mapper,null);

    private ItemController.Draft draft(String fields) {
        return mapper.readValue("""
            {"id":"%s","categoryId":"%s","name":"相机","model":"","brand":"","files":["%s"],%s}
            """.formatted(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),fields),ItemController.Draft.class);
    }

    @Test void amountMustBeWholeFen() {
        assertThrows(JacksonException.class,()->draft("\"priceFen\":1.5"));
        try (var factory=Validation.buildDefaultValidatorFactory()) {
            var validator=factory.getValidator();
            for (String value: List.of("null","0","999999999999"))
                assertTrue(validator.validate(draft("\"priceFen\":"+value)).isEmpty());
            for (String value: List.of("-1","1000000000000"))
                assertFalse(validator.validate(draft("\"priceFen\":"+value)).isEmpty());
        }
    }

    @Test void datesUseBusinessZoneAndAllowLeapDay() {
        assertDoesNotThrow(()->controller.validateDraft(draft("""
            "purchasedOn":"2024-02-29","retiredOn":"2024-03-10","warrantyUntil":"2024-04-01"
            """)));
        assertDoesNotThrow(()->controller.validateDraft(draft("\"retiredOn\":\"2024-03-10\"")));
        assertThrows(JacksonException.class,()->draft("\"purchasedOn\":\"2024-02-30\""));
        for (String fields: List.of("\"purchasedOn\":\"2024-03-11\"","\"retiredOn\":\"2024-03-11\"",
                "\"purchasedOn\":\"0000-01-01\"","\"purchasedOn\":\"2024-02-29\",\"warrantyUntil\":\"2024-02-28\"",
                "\"purchasedOn\":\"2024-02-29\",\"retiredOn\":\"2024-02-28\""))
            assertThrows(Problem.class,()->controller.validateDraft(draft(fields)));
    }
}
