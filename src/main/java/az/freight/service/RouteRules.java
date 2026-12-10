package az.freight.service;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Marşrut və vaxt üzrə real həyat yoxlamaları (deterministik, AI-dan asılı deyil):
 * keçmiş tarix, çatdırılma yükləmədən əvvəl, fiziki çatmayan müddət (sürücünün istirahəti daxil),
 * Naxçıvan (anklav, tranzit), işğaldan azad olunmuş ərazilər (icazə), qışda dağ yolları, bayram/bazar günü,
 * təcili sifariş və boş maşın yoxluğu, eyni ünvan.
 */
public final class RouteRules {

    static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    static final double ROAD_FACTOR = 1.3;          // düz xətt → yol məsafəsi
    static final double AVG_KMH = 60;               // yük maşını, şəhərlərarası orta
    static final double DRIVE_BLOCK_H = 4.5;        // 4.5 saat sürmədən sonra 45 dəq fasilə
    static final double BREAK_H = 0.75;
    static final double HANDLING_H = 1.0;           // yükləmə + boşaltma

    static final Set<String> NAXCIVAN = Set.of("Naxçıvan", "Şərur", "Ordubad", "Culfa", "Babək", "Şahbuz");
    static final Set<String> LIBERATED = Set.of("Şuşa", "Xankəndi", "Kəlbəcər", "Laçın", "Cəbrayıl", "Zəngilan",
            "Füzuli", "Ağdam", "Xocalı");
    static final Set<String> MOUNTAIN = Set.of("Lerik", "Yardımlı", "Qusar", "Daşkəsən", "Gədəbəy", "Kəlbəcər",
            "Laçın", "Şuşa", "Şahbuz", "Ordubad", "Xızı");
    /** Sabit tarixli rəsmi bayramlar (dini bayramlar hər il dəyişir — köməkçi ayrıca soruşur) */
    static final Set<MonthDay> HOLIDAYS = Set.of(
            MonthDay.of(1, 1), MonthDay.of(1, 2), MonthDay.of(3, 8),
            MonthDay.of(3, 20), MonthDay.of(3, 21), MonthDay.of(3, 22), MonthDay.of(3, 23), MonthDay.of(3, 24),
            MonthDay.of(5, 9), MonthDay.of(5, 28), MonthDay.of(6, 15), MonthDay.of(6, 26),
            MonthDay.of(11, 8), MonthDay.of(11, 9), MonthDay.of(12, 31));

    public record Input(String pickupCity, double[] pickup, String pickupAddress,
                        String destCity, double[] dest, String destAddress,
                        Instant pickupFrom, Instant deliveryTo, boolean urgent, long freeTrucksNow) { }

    /**
     * @param errors      sifariş bu halda yaradılmamalıdır (müştəri ilə dəqiqləşdir)
     * @param warnings    müştəriyə deyilməli və sifarişə qeyd kimi yazılmalıdır
     * @param dispatcher  dispetçer əl ilə baxmalıdır (avtopilot təyin etməsin)
     */
    public record Result(List<String> errors, List<String> warnings, boolean dispatcher, double roadKm, double minHours) {

        public String toText() {
            StringBuilder sb = new StringBuilder("MARŞRUT: ~").append(Math.round(roadKm)).append(" km yol, minimum ~")
                    .append(String.format(Locale.ROOT, "%.1f", minHours)).append(" saat (fasilələr və yükləmə daxil)\n");
            if (!errors.isEmpty()) {
                sb.append("XƏTA (sifariş yaratma, müştəri ilə dəqiqləşdir):\n");
                errors.forEach(e -> sb.append("  - ").append(e).append('\n'));
            }
            if (!warnings.isEmpty()) {
                sb.append("Müştəriyə de:\n");
                warnings.forEach(w -> sb.append("  - ").append(w).append('\n'));
            }
            if (dispatcher) sb.append("Bu sifariş dispetçerin əl ilə təsdiqinə düşəcək.\n");
            return sb.toString();
        }
    }

    private RouteRules() {
    }

    public static Result check(Input in, ZonedDateTime now) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean dispatcher = false;

        double km = in.pickup() == null || in.dest() == null ? 0
                : haversineKm(in.pickup()[0], in.pickup()[1], in.dest()[0], in.dest()[1]) * ROAD_FACTOR;
        boolean pN = NAXCIVAN.contains(in.pickupCity()), dN = NAXCIVAN.contains(in.destCity());
        boolean transit = pN != dN;
        // Naxçıvan tranziti: yol ~1.7 dəfə uzun (dolama), üstəlik sərhəd/gömrük — ən azı 1 gün
        if (transit) km *= 1.7;
        double minH = minHours(km) + (transit ? 24 : 0);

        // ---- eyni yer
        if (in.pickupCity() != null && in.pickupCity().equals(in.destCity())) {
            String a = norm(in.pickupAddress()), b = norm(in.destAddress());
            if (a.isEmpty() || b.isEmpty() || a.equals(b) || a.equals(norm(in.pickupCity()))) {
                errors.add("Yükləmə və çatdırılma eyni yerdir (" + in.pickupCity() + "): şəhərdaxili daşımadırsa dəqiq hər iki ünvanı soruş");
            }
        }

        // ---- vaxt
        Instant nowI = now.toInstant();
        if (in.pickupFrom() != null && in.pickupFrom().isBefore(nowI.minus(Duration.ofMinutes(30)))) {
            errors.add("Yükləmə vaxtı keçmişdədir (" + local(in.pickupFrom()) + ")");
        }
        if (in.deliveryTo() != null && in.deliveryTo().isBefore(nowI)) {
            errors.add("Çatdırılma son vaxtı keçmişdədir (" + local(in.deliveryTo()) + ")");
        }
        if (in.pickupFrom() != null && in.deliveryTo() != null && !in.deliveryTo().isAfter(in.pickupFrom())) {
            errors.add("Çatdırılma vaxtı yükləmədən əvvəldir");
        }
        if (in.deliveryTo() != null && errors.isEmpty() && km > 0) {
            Instant start = in.pickupFrom() != null && in.pickupFrom().isAfter(nowI) ? in.pickupFrom() : nowI;
            double available = Duration.between(start, in.deliveryTo()).toMinutes() / 60.0;
            if (available < minH) {
                errors.add(String.format(Locale.ROOT, "Bu müddətdə çatdırmaq fiziki mümkün deyil: ~%d km, ən azı %.1f saat lazımdır, "
                        + "verilən vaxt %.1f saatdır. Daha gec çatdırılma və ya daha tez yükləmə təklif et", Math.round(km), minH, available));
            } else if (available < minH * 1.3) {
                warnings.add(String.format(Locale.ROOT, "Vaxt çox sıxdır (%.1f saat, lazım olan ~%.1f): tıxac və ya gecikmə olarsa çatmaya bilər",
                        available, minH));
            }
        }
        if (in.pickupFrom() != null && in.pickupFrom().isAfter(nowI.plus(Duration.ofDays(90)))) {
            warnings.add("Yükləmə 3 aydan çox sonradır: qiymət və maşın sonra dəqiqləşəcək");
        }
        if (in.pickupFrom() != null) {
            LocalDate day = in.pickupFrom().atZone(BAKU).toLocalDate();
            if (HOLIDAYS.contains(MonthDay.from(day))) {
                warnings.add("Yükləmə günü (" + day + ") rəsmi bayramdır" + (day.getMonthValue() == 3 ? " (Novruz)" : "") + ": anbarlar bağlı ola bilər, qəbul edən tərəfin işlədiyini dəqiqləşdir");
            } else if (day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                warnings.add("Yükləmə bazar gününədir: anbarın işlədiyini dəqiqləşdir");
            }
            var local = in.pickupFrom().atZone(BAKU);
            int hour = local.getHour();
            boolean noTime = hour == 0 && local.getMinute() == 0;   // yalnız tarix verilib: gecə yükləməsi sayılmır
            if (!noTime && (hour < 6 || hour >= 22)) warnings.add("Gecə yükləməsi (" + hour + ":00): hər iki ünvanda qəbul edən olacaqmı?");
        }

        if (in.deliveryTo() != null) {
            LocalDate dday = in.deliveryTo().atZone(BAKU).toLocalDate();
            boolean samePickupDay = in.pickupFrom() != null && in.pickupFrom().atZone(BAKU).toLocalDate().equals(dday);
            if (!samePickupDay && HOLIDAYS.contains(MonthDay.from(dday))) {
                warnings.add("Çatdırılma günü (" + dday + ") rəsmi bayramdır" + (dday.getMonthValue() == 3 ? " (Novruz)" : "")
                        + ": qəbul edən anbarın işlədiyini dəqiqləşdir");
            }
        }

        // ---- təcili, amma boş maşın yoxdur
        boolean soon = in.urgent() || (in.pickupFrom() != null && in.pickupFrom().isBefore(nowI.plus(Duration.ofHours(3))));
        if (soon && in.freeTrucksNow() == 0) {
            warnings.add("Hazırda bu yük üçün boş maşın yoxdur: yaxın saatlarda təyinat zəmanət deyil, dispetçer ən tez variantı deyəcək");
            dispatcher = true;
        }

        // ---- Azərbaycana xas marşrutlar
        if (transit) {
            warnings.add("Naxçıvan ilə əsas ərazi arasında birbaşa yol yoxdur: daşıma tranzitlə (İran və ya Gürcüstan–Türkiyə) gedir, "
                    + "gömrük/tranzit sənədləri və 1–3 gün lazımdır. Qiymət və vaxtı dispetçer təsdiqləyəcək");
            dispatcher = true;
        }
        if (LIBERATED.contains(in.pickupCity()) || LIBERATED.contains(in.destCity())) {
            warnings.add("İşğaldan azad olunmuş ərazilərə giriş üçün xüsusi icazə tələb oluna bilər: maşın və sürücü əvvəlcədən qeydiyyatdan keçir, "
                    + "dispetçer bunu təşkil edəcək (vaxt əlavə edin)");
            dispatcher = true;
        }
        int month = (in.pickupFrom() != null ? in.pickupFrom().atZone(BAKU) : now).getMonthValue();
        boolean winter = month == 12 || month <= 2;
        if (winter && (MOUNTAIN.contains(in.pickupCity()) || MOUNTAIN.contains(in.destCity()))) {
            warnings.add("Qışda dağ yolu (" + (MOUNTAIN.contains(in.destCity()) ? in.destCity() : in.pickupCity())
                    + "): qar/buz səbəbindən gecikmə və yol bağlanması ola bilər, zəncir lazımdır");
        }
        return new Result(errors, warnings, dispatcher, km, minH);
    }

    /** Minimum vaxt: sürmə + hər 4.5 saatdan sonra 45 dəq fasilə + yükləmə/boşaltma */
    static double minHours(double roadKm) {
        double drive = roadKm / AVG_KMH;
        return drive + Math.floor(drive / DRIVE_BLOCK_H) * BREAK_H + HANDLING_H;
    }

    static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static String local(Instant i) {
        return i.atZone(BAKU).toLocalDateTime().withSecond(0).withNano(0).toString().replace('T', ' ');
    }
}
