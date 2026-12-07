package az.freight.notification.push;

/**
 * GET /api/{scope}/push/config cavabı. enabled=false olanda frontend "telefon bildirişləri" düyməsini göstərmir.
 * Sahələr Firebase veb konfiqurasiyasıdır (gizli deyil). devices = bu istifadəçinin qeydiyyatlı cihaz sayı.
 */
public record PushConfigDto(boolean enabled, String apiKey, String authDomain, String projectId,
                            String messagingSenderId, String appId, String vapidKey, int devices) {

    static PushConfigDto disabled() {
        return new PushConfigDto(false, null, null, null, null, null, null, 0);
    }
}
