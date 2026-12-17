package az.freight.pricing;

import az.freight.dto.OrderDto;
import az.freight.entity.Customer;
import az.freight.entity.Order;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Qiymət + müştərinin tarixçəsinə görə endirim. Sifariş yaradılarkən qiymət sahələrini yalnız bu yazır. */
@Service
public class QuoteService {

    private final Pricing pricing;
    private final DiscountPolicy policy;
    private final CustomerLedger ledger;
    private final Clock clock;

    @Autowired
    public QuoteService(Pricing pricing, DiscountPolicy policy, CustomerLedger ledger) {
        this(pricing, policy, ledger, Clock.systemUTC());
    }

    QuoteService(Pricing pricing, DiscountPolicy policy, CustomerLedger ledger, Clock clock) {
        this.pricing = pricing;
        this.policy = policy;
        this.ledger = ledger;
        this.clock = clock;
    }

    /**
     * @param quote          endirimsiz təxmin
     * @param offer          müştəriyə mümkün endirim
     * @param appliedPercent tətbiq olunan
     * @param finalPrice     endirimli qiymət (aralığın ortası)
     */
    public record Result(PriceQuote quote, DiscountOffer offer, double appliedPercent, double finalPrice) {
        public String reason() {
            return appliedPercent <= 0 ? null : String.join("; ", offer.reasons());
        }
    }

    public PriceQuote quote(OrderDto d, int trips) {
        double fromLat = d.getPickupLat() != null ? d.getPickupLat() : d.getLat();
        double fromLon = d.getPickupLon() != null ? d.getPickupLon() : d.getLon();
        return pricing.quote(new Pricing.Input(fromLat, fromLon, d.getLat(), d.getLon(),
                d.getCargoType() == null ? null : d.getCargoType().name(), d.getTons(), d.isHazardous(), d.isFragile(),
                d.isUrgent(), d.isNeedsLoadingHelp(), d.isNeedsUnloadingHelp(), d.getDeclaredValue(), d.isNeedsInsurance(), trips));
    }

    /** Müştəri üçün: endirim tarixçəyə görə; {@code requested} limitə salınır (null → əsas endirim). */
    public Result forCustomer(Customer c, OrderDto d, int trips, Double requested) {
        PriceQuote q = quote(d, trips);
        DiscountOffer offer = offer(c, q.estimate());
        double applied = offer.apply(requested);
        return new Result(q, offer, applied, q.discounted(applied));
    }

    public DiscountOffer offer(Customer c, double estimate) {
        CustomerLedger.Stats stats = ledger.stats(c.getId());
        List<CustomerLedger.Unpaid> unpaid = ledger.unpaid(c.getId(), c.getPaymentTermsDays());
        return policy.offer(stats, unpaid, estimate, Instant.now(clock));
    }

    public List<CustomerLedger.Unpaid> unpaid(Customer c) {
        return ledger.unpaid(c.getId(), c.getPaymentTermsDays());
    }

    public Instant now() {
        return Instant.now(clock);
    }

    /**
     * Yeni müştəri sifarişinə qiyməti yazır. {@code approvedPercent} yalnız serverin öz kodundan gəlir
     * (köməkçi əvvəlcədən limitə salıb); null → tarixçəyə görə əsas endirim.
     */
    public void applyForCustomer(Order e, OrderDto d, Customer c, Double approvedPercent) {
        PriceQuote q = quote(d, 1);
        double applied;
        String reason;
        if (approvedPercent != null) {
            applied = Math.max(0, Math.min(pricing.props().discount().max(), approvedPercent));
            reason = applied > 0 ? "Köməkçi ilə razılaşdırılıb: " + Pricing.fmt(applied) + "%" : null;
        } else {
            DiscountOffer offer = offer(c, q.estimate());
            applied = offer.basePercent();
            reason = applied > 0 ? String.join("; ", offer.reasons()) : null;
        }
        e.setEstimatedPrice(q.estimate());
        e.setDiscountPercent(applied);
        e.setDiscountReason(reason == null ? null : reason.length() > 300 ? reason.substring(0, 300) : reason);
        e.setPrice(pricing.props().autoPrice() ? q.discounted(applied) : null);
    }

    /** Dispetçerin sifarişi: təxmin məlumat üçün yazılır, qiyməti dispetçer özü qoyur. */
    public void applyForStaff(Order e, OrderDto d) {
        e.setEstimatedPrice(quote(d, 1).estimate());
    }
}
