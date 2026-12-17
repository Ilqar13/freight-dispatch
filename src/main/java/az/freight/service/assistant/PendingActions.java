package az.freight.service.assistant;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Müştəri başına bir gözləyən əməliyyat (yenisi köhnəni əvəz edir) və son icra olunanın nəticəsi
 * (təkrar "bəli" ikinci sifariş açmasın). 30 dəqiqə yaşayır. Tək instansda yaddaşda ({@link InMemoryPendingActions}),
 * bir neçə instansda Redis-də ({@code RedisPendingActions}).
 */
public interface PendingActions {

    Duration TTL = Duration.ofMinutes(30);

    record Done(String actionId, String text, Instant at) { }

    Instant now();

    void put(PendingAction a);

    Optional<PendingAction> current(Long customerId);

    /** Atomik götürmə: iki paralel təsdiqdən yalnız biri icra edir. */
    boolean take(PendingAction a);

    /** İcra alınmadısa layihəni geri qoy (başqası artıq yenisini qoymayıbsa). */
    void restore(PendingAction a);

    void discard(Long customerId, String actionId);

    void markDone(Long customerId, String actionId, String text);

    Optional<Done> recentlyDone(Long customerId);

    /** Metrika üçün: gözləyən layihə sayı (təxmini). */
    int size();
}
