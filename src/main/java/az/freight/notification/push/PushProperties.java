package az.freight.notification.push;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Firebase Cloud Messaging ayarları (application.yml → push.firebase.*).
 *
 * @param enabled     push göndərilsinmi (false = heç nə etmir, tətbiq Firebase-siz işləyir)
 * @param credentials service account JSON faylının yolu (GİZLİDİR: repoya yox, serverdə saxlanır).
 *                    Boşdursa GOOGLE_APPLICATION_CREDENTIALS mühit dəyişəni işlədilir
 * @param apiKey      veb tətbiqin konfiqurasiyası (Firebase konsolu → Project settings → Your apps).
 *                    Bunlar açıq məlumatdır: brauzerə onsuz da göndərilir
 * @param vapidKey    Cloud Messaging → Web Push certificates → açıq açar (public key)
 */
@ConfigurationProperties(prefix = "push.firebase")
public record PushProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String credentials,
        @DefaultValue("") String apiKey,
        @DefaultValue("") String projectId,
        @DefaultValue("") String senderId,
        @DefaultValue("") String appId,
        @DefaultValue("") String vapidKey,
        @DefaultValue("60") int staleDays
) {
}
