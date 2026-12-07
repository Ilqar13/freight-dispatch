package az.freight.util;

import java.util.Locale;

/** Giriş e-poçtu: kənar boşluqsuz və kiçik hərflə (V104 unikal indeksi LOWER(email) üzərindədir). */
public final class EmailUtil {
    private EmailUtil() {}

    public static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    public static String normalizeOrNull(String email) {
        String e = normalize(email);
        return e.isEmpty() ? null : e;
    }
}
