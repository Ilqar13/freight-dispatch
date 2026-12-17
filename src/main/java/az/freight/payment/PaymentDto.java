package az.freight.payment;

import java.time.Instant;

/** Ödəniş tarixçəsi (dispetçer). Kart linki göstərilmir. */
public record PaymentDto(Long id, double amount, String currency, String method, String provider, String status,
                         String reference, String message, String actor, Instant createdAt, Instant completedAt,
                         java.time.LocalDate paidOn, Instant voidedAt, String voidReason) {

    static PaymentDto of(Payment p) {
        return new PaymentDto(p.getId(), p.getAmount(), p.getCurrency(), p.getMethod(), p.getProvider(), p.getStatus(),
                p.getReference(), p.getMessage(), p.getActor(), p.getCreatedAt(), p.getCompletedAt(),
                p.getPaidOn(), p.getVoidedAt(), p.getVoidReason());
    }
}
