package az.freight.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Onlayn ödəniş.
 *
 * @param provider    none (kartla ödəniş yoxdur), epoint, dev (yalnız lokal sınaq: saxta ödəniş səhifəsi)
 * @param publicUrl   backendin xaricdən görünən ünvanı (boş: nisbi /api/..., frontend proksisi ilə işləyir)
 * @param successUrl  ödənişdən sonra müştəri bura qayıdır
 * @param errorUrl    alınmayanda
 */
@ConfigurationProperties(prefix = "payments")
public record PaymentsProperties(String provider, String publicUrl, String successUrl, String errorUrl, Epoint epoint) {

    public PaymentsProperties {
        provider = provider == null || provider.isBlank() ? "none" : provider.trim().toLowerCase(java.util.Locale.ROOT);
        publicUrl = publicUrl == null ? "" : publicUrl.replaceAll("/+$", "");
        if (successUrl == null || successUrl.isBlank()) successUrl = "/?payment=success";
        if (errorUrl == null || errorUrl.isBlank()) errorUrl = "/?payment=failed";
        if (epoint == null) epoint = new Epoint(null, null, null);
    }

    /** Açarlar yalnız mühit dəyişənindən (EPOINT_PUBLIC_KEY, EPOINT_PRIVATE_KEY). */
    public record Epoint(String publicKey, String privateKey, String url) {
        public Epoint {
            if (url == null || url.isBlank()) url = "https://epoint.az";
        }

        public boolean configured() {
            return publicKey != null && !publicKey.isBlank() && privateKey != null && !privateKey.isBlank();
        }
    }
}
