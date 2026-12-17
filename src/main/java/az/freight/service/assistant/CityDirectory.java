package az.freight.service.assistant;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Köməkçinin tanıdığı şəhərlər və rayon mərkəzləri. Xəritə seçimi olmayan söhbətdə ünvan şəhər mərkəzinə bağlanır,
 * dispetçer xəritədə dəqiqləşdirə bilər.
 */
public final class CityDirectory {

    private static final Map<String, double[]> CITIES = new LinkedHashMap<>();
    static {
        CITIES.put("Bakı", new double[]{40.4093, 49.8671});
        CITIES.put("Sumqayıt", new double[]{40.5897, 49.6686});
        CITIES.put("Gəncə", new double[]{40.6828, 46.3606});
        CITIES.put("Şəki", new double[]{41.1919, 47.1706});
        CITIES.put("Mingəçevir", new double[]{40.7703, 47.0496});
        CITIES.put("Şirvan", new double[]{39.9318, 48.9201});
        CITIES.put("Lənkəran", new double[]{38.7529, 48.8475});
        CITIES.put("Şamaxı", new double[]{40.6314, 48.6414});
        CITIES.put("Qəbələ", new double[]{40.9981, 47.8458});
        CITIES.put("Naxçıvan", new double[]{39.2089, 45.4122});
        CITIES.put("Xaçmaz", new double[]{41.4591, 48.8020});
        CITIES.put("Quba", new double[]{41.3611, 48.5133});
        CITIES.put("Şəmkir", new double[]{40.8297, 46.0167});
        CITIES.put("Yevlax", new double[]{40.6197, 47.1500});
        CITIES.put("Bərdə", new double[]{40.3744, 47.1264});
        CITIES.put("Salyan", new double[]{39.5927, 48.9786});
        CITIES.put("Göyçay", new double[]{40.6531, 47.7406});
        CITIES.put("Masallı", new double[]{39.0342, 48.6589});
        // Rayon mərkəzləri (ünvan dəqiq deyilsə sifariş rayon mərkəzinə bağlanır, dispetçer xəritədə düzəldə bilər)
        CITIES.put("Abşeron", new double[]{40.4483, 49.7556});
        CITIES.put("Xırdalan", new double[]{40.4483, 49.7556});
        CITIES.put("Ələt", new double[]{39.9500, 49.4100});
        CITIES.put("Sabirabad", new double[]{40.0087, 48.4770});
        CITIES.put("Ağcabədi", new double[]{40.0530, 47.4594});
        CITIES.put("Ağdam", new double[]{39.9911, 46.9297});
        CITIES.put("Ağdaş", new double[]{40.6469, 47.4769});
        CITIES.put("Ağstafa", new double[]{41.1189, 45.4539});
        CITIES.put("Ağsu", new double[]{40.5708, 48.4008});
        CITIES.put("Astara", new double[]{38.4560, 48.8750});
        CITIES.put("Balakən", new double[]{41.7258, 46.4083});
        CITIES.put("Beyləqan", new double[]{39.7756, 47.6186});
        CITIES.put("Biləsuvar", new double[]{39.4583, 48.5450});
        CITIES.put("Cəbrayıl", new double[]{39.3994, 47.0261});
        CITIES.put("Cəlilabad", new double[]{39.2092, 48.4919});
        CITIES.put("Culfa", new double[]{38.9558, 45.6308});
        CITIES.put("Daşkəsən", new double[]{40.5203, 46.0778});
        CITIES.put("Füzuli", new double[]{39.6003, 47.1453});
        CITIES.put("Gədəbəy", new double[]{40.5700, 45.8106});
        CITIES.put("Goranboy", new double[]{40.6103, 46.7897});
        CITIES.put("Göygöl", new double[]{40.5856, 46.3189});
        CITIES.put("Hacıqabul", new double[]{40.0394, 48.9203});
        CITIES.put("İmişli", new double[]{39.8697, 48.0597});
        CITIES.put("İsmayıllı", new double[]{40.7853, 48.1514});
        CITIES.put("Kəlbəcər", new double[]{40.1031, 46.0383});
        CITIES.put("Kürdəmir", new double[]{40.3456, 48.1606});
        CITIES.put("Laçın", new double[]{39.6383, 46.5461});
        CITIES.put("Lerik", new double[]{38.7736, 48.4150});
        CITIES.put("Naftalan", new double[]{40.5067, 46.8250});
        CITIES.put("Neftçala", new double[]{39.3586, 49.2469});
        CITIES.put("Oğuz", new double[]{41.0708, 47.4653});
        CITIES.put("Ordubad", new double[]{38.9089, 46.0272});
        CITIES.put("Qax", new double[]{41.4225, 46.9242});
        CITIES.put("Qazax", new double[]{41.0933, 45.3661});
        CITIES.put("Qobustan", new double[]{40.5325, 48.9283});
        CITIES.put("Qusar", new double[]{41.4275, 48.4300});
        CITIES.put("Saatlı", new double[]{39.9322, 48.3689});
        CITIES.put("Samux", new double[]{40.7647, 46.4086});
        CITIES.put("Siyəzən", new double[]{41.0783, 49.1061});
        CITIES.put("Şabran", new double[]{41.2156, 48.9867});
        CITIES.put("Şahbuz", new double[]{39.4072, 45.5739});
        CITIES.put("Şərur", new double[]{39.5536, 44.9847});
        CITIES.put("Şuşa", new double[]{39.7581, 46.7486});
        CITIES.put("Tərtər", new double[]{40.3450, 46.9289});
        CITIES.put("Tovuz", new double[]{40.9922, 45.6289});
        CITIES.put("Ucar", new double[]{40.5186, 47.6542});
        CITIES.put("Xankəndi", new double[]{39.8153, 46.7519});
        CITIES.put("Xızı", new double[]{40.9108, 49.0736});
        CITIES.put("Xocalı", new double[]{39.9128, 46.7903});
        CITIES.put("Yardımlı", new double[]{38.9058, 48.2400});
        CITIES.put("Zaqatala", new double[]{41.6336, 46.6433});
        CITIES.put("Zəngilan", new double[]{39.0861, 46.6553});
        CITIES.put("Zərdab", new double[]{40.2183, 47.7083});
    }

    private CityDirectory() {
    }

    /** {lat, lon} və ya null (siyahıda yoxdur). */
    public static double[] coords(String city) {
        double[] p = city == null ? null : CITIES.get(city);
        return p == null ? null : p.clone();
    }

    public static Set<String> names() {
        return Collections.unmodifiableSet(CITIES.keySet());
    }

    /** "Nizami küç. 5" → "Gəncə, Nizami küç. 5": sürücü və dispetçer şəhəri ünvandan görməlidir. */
    public static String withCity(String city, String address) {
        if (address == null || address.isBlank()) return city;
        String a = address.trim();
        if (city == null || city.isBlank()) return a;
        String stem = city.toLowerCase(Locale.ROOT);
        if (stem.length() > 4) stem = stem.substring(0, stem.length() - 1);   // Gəncə → gənc (Gəncəyə, Gəncədə)
        return a.toLowerCase(Locale.ROOT).contains(stem) ? a : city + ", " + a;
    }
}
