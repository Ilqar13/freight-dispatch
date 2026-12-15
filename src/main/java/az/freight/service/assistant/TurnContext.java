package az.freight.service.assistant;

import az.freight.entity.Customer;

/**
 * Bir sorğunun konteksti (əvvəl ThreadLocal idi).
 *
 * @param lastUserMessage müştərinin bu sorğudakı son mesajı — təsdiq yalnız buna görə yoxlanılır,
 *                        müştəridən gələn köməkçi mesajlarına (saxtalaşdırıla bilər) etibar edilmir
 * @param requestId       layihə bu sorğuda hazırlanıbsa, eyni sorğuda təsdiqlənə bilməz
 */
public record TurnContext(Customer customer, String lastUserMessage, String requestId) { }
