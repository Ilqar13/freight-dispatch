package az.freight.pricing;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Təxmini qiymət tarifləri (AZN). Yekun qiyməti dispetçer dəyişə bilər; bunlar müştəriyə deyilən aralıq üçündür.
 *
 * @param autoPrice     true: müştəri sifarişində yekun qiymət təxmindən (endirimli) avtomatik yazılır,
 *                      false: qiyməti dispetçer qoyur (onlayn ödəniş o vaxta qədər mümkün deyil)
 * @param baseFee       hər reysə sabit (çağırış, sənədlər)
 * @param minPrice      bir reysin ən aşağı qiyməti
 * @param perKm         yük növünə görə 1 km (yol məsafəsi) qiyməti
 * @param perTonKm      əlavə: hər ton × km
 * @param roadFactor    düz xətt → yol məsafəsi əmsalı
 * @param rangePct      müştəriyə deyilən aralıq: ±faiz
 */
@ConfigurationProperties(prefix = "pricing")
public record PricingProperties(
        boolean autoPrice,
        double baseFee,
        double minPrice,
        Map<String, Double> perKm,
        double perTonKm,
        double roadFactor,
        double hazardousPct,
        double fragilePct,
        double urgentPct,
        double loadingHelp,
        double insurancePct,
        double rangePct,
        Discount discount) {

    public PricingProperties {
        if (perKm == null || perKm.isEmpty()) {
            perKm = Map.of("DRY_GOODS", 1.1, "FROZEN_FOOD", 1.5, "LIQUID", 1.6, "CONTAINER", 1.4,
                    "HEAVY_MACHINERY", 2.2, "BULK_MATERIAL", 1.2);
        }
        if (baseFee <= 0) baseFee = 30;
        if (minPrice <= 0) minPrice = 50;
        if (perTonKm < 0) perTonKm = 0;
        if (roadFactor < 1) roadFactor = 1.3;
        if (rangePct <= 0) rangePct = 10;
        if (discount == null) discount = new Discount(0, 0, 0, 0);
    }

    /**
     * Endirim limitləri (faiz).
     *
     * @param firstOrder    ilk sifariş
     * @param negotiation   müştəri israr etsə əsas endirimin üstünə ən çox bu qədər
     * @param max           heç vaxt bundan çox deyil
     * @param bigOrderFrom  təxmini qiymət bundan çoxdursa (AZN) +2% həcm endirimi
     */
    public record Discount(double firstOrder, double negotiation, double max, double bigOrderFrom) {
        public Discount {
            if (firstOrder <= 0) firstOrder = 5;
            if (negotiation <= 0) negotiation = 3;
            if (max <= 0) max = 15;
            if (bigOrderFrom <= 0) bigOrderFrom = 1500;
        }
    }

    public double rate(String cargoType) {
        Double r = cargoType == null ? null : perKm.get(cargoType);
        return r == null ? perKm.getOrDefault("DRY_GOODS", 1.1) : r;
    }
}
