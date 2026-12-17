package az.freight.service.assistant;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Yaddaşda (tək instans). Bir neçə instansda {@code RedisPendingActions} işlədilir.
 * Müştəri başına bir gözləyən əməliyyat (yenisi köhnəni əvəz edir) və son icra olunanın nəticəsi
 * (təkrar "bəli" ikinci sifariş açmasın, mövcud nömrə deyilsin). Yaddaşdadır, 30 dəqiqə yaşayır:
 * server yenidən başlasa layihə itir və köməkçi onu yenidən hazırlayır.
 */
public class InMemoryPendingActions implements PendingActions {

    private final Clock clock;
    private final Map<Long, PendingAction> pending = new ConcurrentHashMap<>();
    private final Map<Long, Done> done = new ConcurrentHashMap<>();
    private volatile Instant lastSweep;

    public InMemoryPendingActions(Clock clock) {
        this.clock = clock;
        this.lastSweep = clock.instant();
    }

    @Override
    public Instant now() {
        return clock.instant();
    }

    @Override
    public void put(PendingAction a) {
        sweep();
        pending.put(a.customerId(), a);
    }

    @Override
    public Optional<PendingAction> current(Long customerId) {
        PendingAction a = pending.get(customerId);
        if (a == null) return Optional.empty();
        if (!a.expiresAt().isAfter(clock.instant())) {
            pending.remove(customerId, a);
            return Optional.empty();
        }
        return Optional.of(a);
    }

    /** Atomik götürmə: iki paralel təsdiqdən yalnız biri icra edir. */
    @Override
    public boolean take(PendingAction a) {
        return pending.remove(a.customerId(), a);
    }

    /** İcra alınmadısa layihəni geri qoy (başqası artıq yenisini qoymayıbsa). */
    @Override
    public void restore(PendingAction a) {
        pending.putIfAbsent(a.customerId(), a);
    }

    @Override
    public void discard(Long customerId, String actionId) {
        pending.computeIfPresent(customerId, (k, a) -> a.id().equals(actionId) ? null : a);
    }

    @Override
    public void markDone(Long customerId, String actionId, String text) {
        done.put(customerId, new Done(actionId, text, clock.instant()));
    }

    @Override
    public Optional<Done> recentlyDone(Long customerId) {
        Done d = done.get(customerId);
        if (d == null || d.at().plus(TTL).isBefore(clock.instant())) return Optional.empty();
        return Optional.of(d);
    }

    @Override
    public int size() {
        return pending.size() + done.size();
    }

    private void sweep() {
        Instant now = clock.instant();
        if (Duration.between(lastSweep, now).compareTo(Duration.ofMinutes(1)) < 0) return;
        lastSweep = now;
        pending.values().removeIf(a -> !a.expiresAt().isAfter(now));
        done.values().removeIf(d -> d.at().plus(TTL).isBefore(now));
    }
}
