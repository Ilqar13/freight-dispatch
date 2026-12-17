package az.freight.dto;

/**
 * Köməkçinin canlı dəstək təklifi. Müraciət hələ yaranmır: müştəri düyməni basanda {@code POST /api/customer/support}.
 *
 * @param topic   PRICE, DELIVERY, DAMAGE; bəlli deyilsə null (müştəri seçir)
 * @param ask     true — əvvəlcə "Kömək edə bildim?" soruşulur
 */
public record SupportOfferDto(String topic, String stage, Long orderId, String orderNo, String summary, boolean ask) { }
