package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class PendingActionsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T08:00:00Z"));
    private final PendingActions store = new InMemoryPendingActions(clock);

    private PendingAction action(String id) {
        Instant now = clock.instant();
        return new PendingAction(id, 7L, PendingAction.Kind.CREATE_ORDER, "xülasə", List.of(), null, null, null,
                "req", now, now.plus(PendingActions.TTL));
    }

    @Test
    void newerDraftReplacesOlderAndTakeIsOnce() {
        PendingAction a = action("A"), b = action("B");
        store.put(a);
        store.put(b);
        assertThat(store.current(7L)).contains(b);
        assertThat(store.take(a)).isFalse();            // köhnə layihə artıq yoxdur
        assertThat(store.take(b)).isTrue();
        assertThat(store.take(b)).isFalse();            // ikinci (paralel) təsdiq icra etmir
        assertThat(store.current(7L)).isEmpty();
    }

    @Test
    void draftsExpire() {
        store.put(action("A"));
        clock.advance(PendingActions.TTL.plus(Duration.ofSeconds(1)));
        assertThat(store.current(7L)).isEmpty();
    }

    @Test
    void doneIsRememberedForTtl() {
        store.markDone(7L, "A", "Sifariş yaradıldı: 166-2026-00001");
        assertThat(store.recentlyDone(7L)).hasValueSatisfying(d -> assertThat(d.actionId()).isEqualTo("A"));
        clock.advance(PendingActions.TTL.plus(Duration.ofMinutes(1)));
        assertThat(store.recentlyDone(7L)).isEmpty();
    }
}
