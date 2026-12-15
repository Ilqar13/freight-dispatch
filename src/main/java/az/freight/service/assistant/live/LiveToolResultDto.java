package az.freight.service.assistant.live;

import az.freight.dto.OrderDto;
import az.freight.dto.PendingActionDto;

/**
 * Alətin nəticəsi.
 *
 * @param result  Gemini-yə {@code toolResponse.functionResponses[i].response.result} kimi qaytarılır
 * @param error   true olanda {@code response.error} kimi qaytarmaq olar
 * @param order   sifariş dəyişibsə (adətən null — sifariş yalnız "Təsdiq et" düyməsi ilə yaranır)
 * @param pending təsdiq gözləyən layihə: tətbiq kartı göstərir ("Təsdiq et" / "İmtina")
 */
public record LiveToolResultDto(String result, boolean error, OrderDto order, PendingActionDto pending) {
}
