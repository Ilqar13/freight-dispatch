package az.freight.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class AssistantResponse {
    private String reply;
    /** Bu cavabda sifariş yaradılıbsa və ya ləğv edilibsə dolu olur: interfeys siyahını yeniləyir. */
    private OrderDto order;
    private boolean ordersChanged;
    /** Təsdiq gözləyən layihə (sifariş və ya ləğv); yoxdursa null. Tətbiq "Təsdiq et" kartını göstərir. */
    private PendingActionDto pending;
    /** Köməkçi canlı operatora qoşulmağı təklif edir (live_support); yoxdursa null. */
    private SupportOfferDto support;

    public AssistantResponse(String reply, OrderDto order, boolean ordersChanged, PendingActionDto pending) {
        this(reply, order, ordersChanged, pending, null);
    }
}
