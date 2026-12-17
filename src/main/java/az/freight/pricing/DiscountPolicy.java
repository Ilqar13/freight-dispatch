package az.freight.pricing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Endirim qaydaları (server qərar verir; köməkçi yalnız bu limitlər daxilində danışır):
 * <ul>
 *   <li>Gecikmiş borc varsa endirim yoxdur.</li>
 *   <li>İlk sifariş: {@code pricing.discount.first-order} (standart 5%).</li>
 *   <li>Sadiqlik (son 12 ayda çatdırılmış): 3+ → 3%, 10+ → 5%, 25+ → 8%, 50+ → 10%.</li>
 *   <li>Dövriyyə: 5 000 AZN+ → +1%, 20 000 AZN+ → +2%.</li>
 *   <li>Böyük sifariş (təxmini qiymət ≥ {@code big-order-from}) → +2%.</li>
 *   <li>Tez-tez ləğv (3+ və 30%-dən çox) → −2%.</li>
 *   <li>Danışıq: əsas endirimin üstünə ən çox {@code negotiation} (standart 3%), ümumi tavan {@code max} (15%).</li>
 * </ul>
 */
@Component
public class DiscountPolicy {

    private final PricingProperties.Discount limits;

    public DiscountPolicy(PricingProperties props) {
        this.limits = props.discount();
    }

    public DiscountOffer offer(CustomerLedger.Stats s, List<CustomerLedger.Unpaid> unpaid, double estimate, Instant now) {
        List<String> why = new ArrayList<>();
        long overdue = unpaid.stream().filter(u -> u.overdue(now)).count();
        if (overdue > 0) {
            why.add("Gecikmiş ödəniş var (" + overdue + " sifariş): borc bağlanana qədər endirim tətbiq olunmur");
            return new DiscountOffer(0, 0, why);
        }

        double base = 0;
        if (s.firstOrder()) {
            base = limits.firstOrder();
            why.add("İlk sifariş: " + Pricing.fmt(base) + "%");
        } else {
            double loyalty = s.deliveredYear() >= 50 ? 10 : s.deliveredYear() >= 25 ? 8 : s.deliveredYear() >= 10 ? 5
                    : s.deliveredYear() >= 3 ? 3 : 0;
            if (loyalty > 0) {
                base += loyalty;
                why.add("Son 12 ayda " + s.deliveredYear() + " sifariş: " + Pricing.fmt(loyalty) + "%");
            }
            double volume = s.spend() >= 20_000 ? 2 : s.spend() >= 5_000 ? 1 : 0;
            if (volume > 0) {
                base += volume;
                why.add("Ümumi dövriyyə " + Math.round(s.spend()) + " AZN: +" + Pricing.fmt(volume) + "%");
            }
            if (s.cancelled() >= 3 && s.total() > 0 && (double) s.cancelled() / s.total() > 0.3) {
                base -= 2;
                why.add("Sifarişlərin çoxu ləğv olunub: −2%");
            }
        }
        if (estimate >= limits.bigOrderFrom()) {
            base += 2;
            why.add("Böyük sifariş (" + Math.round(estimate) + " AZN): +2%");
        }
        base = Math.max(0, Math.min(limits.max(), base));
        double max = Math.min(limits.max(), base + limits.negotiation());
        if (why.isEmpty()) why.add("Standart qiymət (tarixçəyə görə endirim yoxdur)");
        return new DiscountOffer(DiscountOffer.half(base), DiscountOffer.half(max), why);
    }
}
