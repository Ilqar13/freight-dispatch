package az.freight.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Qiymət və endirim qaydaları (bazasız). */
class PricingTest {

    private static final double BAKU_LAT = 40.4093, BAKU_LON = 49.8671, GANJA_LAT = 40.6828, GANJA_LON = 46.3606;

    private final PricingProperties props = new PricingProperties(true, 30, 50,
            Map.of("DRY_GOODS", 1.1, "FROZEN_FOOD", 1.5), 0.03, 1.3, 25, 10, 20, 25, 0.5, 10,
            new PricingProperties.Discount(5, 3, 15, 1500));
    private final Pricing pricing = new Pricing(props);
    private final DiscountPolicy policy = new DiscountPolicy(props);
    private final Instant now = Instant.parse("2026-12-16T08:00:00Z");

    private Pricing.Input trip(String cargo, double tons, boolean hazardous, boolean fragile, boolean urgent, int trips) {
        return new Pricing.Input(BAKU_LAT, BAKU_LON, GANJA_LAT, GANJA_LON, cargo, tons, hazardous, fragile, urgent,
                false, false, null, false, trips);
    }

    @Test
    void longTripIsPricedByDistanceTypeAndWeight() {
        PriceQuote q = pricing.quote(trip("DRY_GOODS", 10, false, false, false, 1));
        // ~300 km düz xətt × 1.3 ≈ 390 km yol: 30 + 390×1.1 + 10×390×0.03 ≈ 576
        assertThat(q.km()).isBetween(370.0, 410.0);
        assertThat(q.estimate()).isBetween(540.0, 620.0);
        assertThat(q.low()).isLessThan(q.estimate());
        assertThat(q.high()).isGreaterThan(q.estimate());
        assertThat(q.breakdown()).anyMatch(l -> l.startsWith("Reys:")).anyMatch(l -> l.startsWith("Çəki:"));

        PriceQuote frozen = pricing.quote(trip("FROZEN_FOOD", 10, false, false, false, 1));
        assertThat(frozen.estimate()).isGreaterThan(q.estimate());
        PriceQuote unknownType = pricing.quote(trip("SPACESHIP", 10, false, false, false, 1));
        assertThat(unknownType.estimate()).isEqualTo(q.estimate());   // naməlum növ: quru yük tarifi
    }

    @Test
    void shortTripCostsAtLeastTheMinimumAndExtrasAreAdded() {
        Pricing.Input local = new Pricing.Input(40.3850, 49.9560, 40.3870, 49.9580, "DRY_GOODS", 1,
                false, false, false, false, false, null, false, 1);
        assertThat(pricing.quote(local).estimate()).isEqualTo(50);
        assertThat(pricing.quote(local).breakdown()).anyMatch(l -> l.contains("Minimum"));

        Pricing.Input full = new Pricing.Input(40.3850, 49.9560, 40.3870, 49.9580, "DRY_GOODS", 1,
                true, true, true, true, true, 10_000.0, true, 1);
        PriceQuote q = pricing.quote(full);
        // 50 × (1 + 0.25 + 0.10 + 0.20) = 77.5, + 2×25 köməkçi + 50 sığorta = 177.5 → 178
        assertThat(q.estimate()).isEqualTo(178);
        assertThat(q.breakdown()).anyMatch(l -> l.contains("ADR")).anyMatch(l -> l.contains("Sığorta"))
                .anyMatch(l -> l.contains("Boşaltmada"));

        assertThat(pricing.quote(trip("DRY_GOODS", 30, false, false, false, 2)).breakdown()).anyMatch(l -> l.contains("2 reys"));
        assertThat(q.discounted(10)).isEqualTo(160);
    }

    @Test
    void firstOrderGetsWelcomeDiscount() {
        DiscountOffer o = policy.offer(new CustomerLedger.Stats(0, 0, 0, 0, 0), List.of(), 500, now);
        assertThat(o.basePercent()).isEqualTo(5);
        assertThat(o.maxPercent()).isEqualTo(8);
        assertThat(o.reasons()).anyMatch(r -> r.contains("İlk sifariş"));
    }

    @Test
    void loyaltyVolumeAndBigOrderAddUpToTheCap() {
        assertThat(policy.offer(new CustomerLedger.Stats(3, 3, 0, 3, 900), List.of(), 500, now).basePercent()).isEqualTo(3);
        assertThat(policy.offer(new CustomerLedger.Stats(12, 10, 0, 12, 4000), List.of(), 500, now).basePercent()).isEqualTo(5);
        assertThat(policy.offer(new CustomerLedger.Stats(30, 25, 0, 30, 6000), List.of(), 500, now).basePercent()).isEqualTo(9);

        DiscountOffer vip = policy.offer(new CustomerLedger.Stats(80, 60, 0, 80, 50_000), List.of(), 3000, now);
        assertThat(vip.basePercent()).isEqualTo(14);          // 10 + 2 + 2
        assertThat(vip.maxPercent()).isEqualTo(15);           // tavan
        assertThat(vip.reasons()).hasSize(3);

        DiscountOffer none = policy.offer(new CustomerLedger.Stats(1, 1, 0, 1, 100), List.of(), 200, now);
        assertThat(none.basePercent()).isZero();
        assertThat(none.maxPercent()).isEqualTo(3);
        assertThat(none.reasons()).anyMatch(r -> r.contains("Standart"));
    }

    @Test
    void overdueDebtBlocksDiscountAndFrequentCancelsReduceIt() {
        var overdue = new CustomerLedger.Unpaid(1, "166-2026-00001", "DELIVERED", 300, "BANK_TRANSFER",
                now.minus(Duration.ofDays(40)), now.minus(Duration.ofDays(10)));
        var notYet = new CustomerLedger.Unpaid(2, "166-2026-00002", "IN_TRANSIT", 300, "CASH", null, null);
        assertThat(notYet.overdue(now)).isFalse();

        DiscountOffer blocked = policy.offer(new CustomerLedger.Stats(30, 30, 0, 30, 30_000), List.of(overdue, notYet), 3000, now);
        assertThat(blocked.basePercent()).isZero();
        assertThat(blocked.maxPercent()).isZero();
        assertThat(blocked.reasons().get(0)).contains("Gecikmiş");

        DiscountOffer cancels = policy.offer(new CustomerLedger.Stats(10, 10, 6, 16, 2000), List.of(notYet), 500, now);
        assertThat(cancels.basePercent()).isEqualTo(3);       // 5 − 2
    }

    @Test
    void requestedDiscountIsClampedAndRounded() {
        DiscountOffer o = new DiscountOffer(5, 8, List.of("x"));
        assertThat(o.apply(null)).isEqualTo(5);
        assertThat(o.apply(6.3)).isEqualTo(6.5);
        assertThat(o.apply(20.0)).isEqualTo(8);
        assertThat(o.apply(-4.0)).isZero();
    }

    @Test
    void defaultsFillMissingConfiguration() {
        PricingProperties d = new PricingProperties(false, 0, 0, null, -1, 0, 0, 0, 0, 0, 0, 0, null);
        assertThat(d.baseFee()).isEqualTo(30);
        assertThat(d.rate("LIQUID")).isEqualTo(1.6);
        assertThat(d.rate(null)).isEqualTo(1.1);
        assertThat(d.discount().max()).isEqualTo(15);
        assertThat(Pricing.fmt(2.5)).isEqualTo("2.50");
    }
}
