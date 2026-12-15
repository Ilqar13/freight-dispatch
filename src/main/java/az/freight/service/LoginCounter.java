package az.freight.service;

import java.time.Instant;
import java.util.function.ToIntFunction;

/**
 * Uğursuz giriş sayğacı bazada atomik yenilənir ({@code UPDATE … SET failed_attempts = failed_attempts + 1}):
 * eyni anda gələn səhv parollar bir-birinin üzərinə yazmır, hər biri sayılır. Sorğular versiyanı artırmır.
 *
 * @param increment     sayğac +1
 * @param lockIfReached limitə çatıbsa blok qoyur və sayğacı sıfırlayır; 1 — blok bu çağırışda qoyuldu
 * @param reset         uğurlu girişdən sonra sıfırlama
 */
public record LoginCounter(ToIntFunction<Long> increment, LockIfReached lockIfReached, ToIntFunction<Long> reset) {

    @FunctionalInterface
    public interface LockIfReached {
        int apply(Long id, int max, Instant until);
    }
}
