package az.freight.geo;

/**
 * Xəritədə bir nöqtə və onun nə qədər dəqiq olduğu.
 *
 * @param label     qısa ad (siyahıda göstərilir): "Əhmədli", "Nizami küç. 5"
 * @param address   tam ünvan: "Bakı, Əhmədli, Nizami küç. 5"
 * @param city      şəhər (bilinirsə)
 * @param area      məhəllə / rayon / qəsəbə (bilinirsə)
 * @param precision ADDRESS — küçə/bina; AREA — məhəllə mərkəzi; CITY — şəhər mərkəzi
 * @param source    DIRECTORY (öz siyahımız), OSM (OpenStreetMap), CITY (şəhər mərkəzi)
 */
public record GeoPlace(String label, String address, double lat, double lon, String city, String area,
                       Precision precision, String source) {

    public enum Precision { ADDRESS, AREA, CITY }

    /** Köməkçi və dispetçer üçün qısa izah. */
    public String precisionText() {
        return switch (precision) {
            case ADDRESS -> "dəqiq ünvan";
            case AREA -> "məhəllə mərkəzi";
            case CITY -> "şəhər mərkəzi — dəqiq yer dispetçer tərəfindən xəritədə dəqiqləşdiriləcək";
        };
    }
}
