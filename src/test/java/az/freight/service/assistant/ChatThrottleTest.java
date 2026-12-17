package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.freight.exception.ApiException;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ChatThrottleTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T08:00:00Z"));

    @Test
    void limitsPerCustomerPerMinute() {
        ChatThrottle t = new ChatThrottle(3, clock);
        t.acquire(1L);
        t.acquire(1L);
        t.acquire(1L);
        assertThatThrownBy(() -> t.acquire(1L)).isInstanceOf(ApiException.class).hasMessageContaining("tez-tez");
        t.acquire(2L);                                  // başqa müştəri təsirlənmir
        clock.advance(Duration.ofSeconds(61));
        t.acquire(1L);                                  // pəncərə sürüşdü
    }

    @Test
    void idleCustomersAreForgotten() {
        ChatThrottle t = new ChatThrottle(5, clock);
        for (long id = 1; id <= 100; id++) t.acquire(id);
        assertThat(t.trackedKeys()).isEqualTo(100);
        clock.advance(Duration.ofMinutes(2));
        t.acquire(1000L);                               // təmizləmə işə düşür
        assertThat(t.trackedKeys()).isEqualTo(1);
    }
}
