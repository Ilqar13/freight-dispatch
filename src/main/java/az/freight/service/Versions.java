package az.freight.service;

import az.freight.exception.ApiException;
import org.springframework.http.HttpStatus;

/**
 * Eyni anda redaktə (optimistic locking). Forma açılanda {@code version} alınır, yaddaşa verəndə geri göndərilir;
 * bu arada başqası dəyişibsə — 409, heç nə üzərinə yazılmır. {@code version} göndərilməyibsə (köhnə klient,
 * mobil tətbiq) yoxlama atlanır, amma eyni anda gələn iki tranzaksiyanı {@code @Version} yenə qoruyur.
 */
public final class Versions {

    public static final String STALE = "Bu məlumat başqası tərəfindən dəyişdirilib. Səhifəni yeniləyin və yenidən cəhd edin";

    private Versions() {
    }

    public static void check(Long expected, long actual) {
        if (expected != null && expected != actual) {
            throw new ApiException(HttpStatus.CONFLICT, STALE);
        }
    }
}
