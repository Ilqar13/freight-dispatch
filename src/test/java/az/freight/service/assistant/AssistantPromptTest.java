package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.entity.Customer;
import az.freight.enums.CustomerStatus;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/** Sistem mətni String.formatted ilə qurulur: mətndə tək "%" qalsa hər söhbət xəta verir. */
class AssistantPromptTest {

    @Test
    void systemPromptBuildsAndKeepsPercentSigns() {
        Customer c = new Customer();
        c.setName("Test 50% MMC");
        c.setPhone("+994501112233");
        c.setStatus(CustomerStatus.ACTIVE);
        String p = AssistantPrompt.system(c, ZonedDateTime.of(2026, 12, 16, 11, 0, 0, 0, ZoneId.of("Asia/Baku")));
        assertThat(p).contains("Test 50% MMC", "+1%, sonra +1%", "quote_price", "payment_link");
    }
}
