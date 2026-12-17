package az.freight.pricing;

import java.util.List;

/**
 * Təxmini qiymət.
 *
 * @param estimate   endirimsiz təxmini qiymət (aralığın ortası)
 * @param low        aralığın aşağısı
 * @param high       aralığın yuxarısı
 * @param km         hesablanan yol məsafəsi
 * @param breakdown  izah (müştəriyə və dispetçerə)
 */
public record PriceQuote(double estimate, double low, double high, double km, List<String> breakdown) {

    public double discounted(double percent) {
        return Pricing.round(estimate * (1 - percent / 100.0));
    }
}
