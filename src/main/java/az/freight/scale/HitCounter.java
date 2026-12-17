package az.freight.scale;

import java.time.Duration;

/**
 * Sabit pəncərəli sayğac: açar üzrə bu pəncərədəki neçənci müraciətdir. Tək instansda yaddaşda
 * ({@link MemoryHitCounter}), bir neçə instansda Redis-də ({@code RedisHitCounter}, app.redis.enabled=true).
 */
public interface HitCounter {

    /** Sayğacı artırır və yeni dəyəri qaytarır. */
    long hit(String key, Duration window);

    /** Pəncərənin bitməsinə qalan saniyə (Retry-After üçün). */
    long secondsLeft(String key, Duration window);

    /** Testlər üçün: hamısını sıfırla. */
    void reset();
}
