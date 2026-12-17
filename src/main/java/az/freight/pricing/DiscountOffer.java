package az.freight.pricing;

import java.util.List;

/**
 * Müştəriyə təklif olunan endirim.
 *
 * @param basePercent  özü təklif olunan (müştəri soruşmasa da)
 * @param maxPercent   israr etsə ən çox bu qədər (müştəriyə deyilmir)
 * @param reasons      niyə (müştəriyə deyilə bilər)
 */
public record DiscountOffer(double basePercent, double maxPercent, List<String> reasons) {

    /** İstənilən endirimi limitə salır; null → əsas endirim. */
    public double apply(Double requested) {
        if (requested == null) return basePercent;
        return Math.max(0, Math.min(maxPercent, half(requested)));
    }

    static double half(double v) {
        return Math.round(v * 2) / 2.0;
    }
}
