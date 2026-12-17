package az.freight.service.assistant.live;

import java.time.Instant;

/**
 * Canlı danışıq üçün qısa ömürlü Gemini tokeni. Klient onu API açarı əvəzinə işlədir:
 * {@code wss://…/ws/google.ai.generativelanguage.{apiVersion}.GenerativeService.BidiGenerateContentConstrained?access_token={token}}.
 * Model, təlimat, alətlər və səs tokenə serverdə bağlanıb — klientin göndərdiyi konfiqurasiya nəzərə alınmır.
 *
 * @param token          {@code auth_tokens/…} — bir dəfə, bir sessiya üçün
 * @param model          {@code models/…} (setup mesajında)
 * @param apiVersion     WebSocket ünvanındakı versiya (hazırda v1alpha)
 * @param websocketUrl   hazır ünvan (token daxil)
 * @param startBefore    sessiyanı bu vaxta qədər açmaq lazımdır
 * @param expiresAt      sessiya bu vaxt bağlanır
 */
public record LiveSessionDto(String token, String model, String apiVersion, String websocketUrl,
                             Instant startBefore, Instant expiresAt) {
}
