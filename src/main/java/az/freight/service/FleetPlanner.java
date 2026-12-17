package az.freight.service;

import az.freight.entity.Truck;
import az.freight.enums.CargoType;
import az.freight.enums.TruckStatus;
import az.freight.enums.TruckType;
import az.freight.repository.TruckRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * Yükün flota uyğunluğunu yoxlayır: bir maşına sığırmı, neçə maşına bölünməlidir, ümumiyyətlə mümkündürmü.
 * Qərar deterministikdir (AI təxmin etmir); köməkçi bu nəticəni müştəriyə izah edir və təklif verir.
 *
 * Nəzərə alınır: maşın tipi, yükgötürmə, həcm, kuzov ölçüləri (ən böyük parça), ADR, temperatur, təmirdə olanlar.
 */
@Service
public class FleetPlanner {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(FleetPlanner.class);

    /** Yol qaydası: yerdən ümumi hündürlük 4 m; platformanın döşəməsi ~1.2 m */
    static final double FLATBED_MAX_PIECE_HEIGHT = 2.8;
    /** Adi yarımqoşqunun kuzovu ≤ 13.6 m, eni ≤ 2.55 m: ölçüsü bazada olmayan maşın üçün bu hədd yoxlanılır */
    static final double LEGAL_MAX_BODY_LENGTH = 13.6;
    static final double LEGAL_MAX_WIDTH = 2.55;
    static final double FLATBED_MAX_PIECE_WIDTH = 2.55;
    private static final int MAX_PARTS = 20;

    private final TruckRepository trucks;

    public FleetPlanner(TruckRepository trucks) {
        this.trucks = trucks;
    }

    public record Request(CargoType cargoType, double tons, Double volumeM3,
                          Double pieceLengthM, Double pieceWidthM, Double pieceHeightM,
                          Double heaviestPieceTons, boolean divisible, boolean hazardous,
                          Double tempMin, Double tempMax) { }

    public record Part(int index, TruckType truckType, double tons, Double volumeM3) { }

    public enum Verdict { SINGLE_TRUCK, SPLIT, MULTI_TRIP, IMPOSSIBLE, INVALID }

    public record Plan(Verdict verdict, List<Part> parts, int trips, double maxTonsPerTruck,
                       List<String> problems, List<String> warnings, List<String> options,
                       Map<TruckType, String> fleet) {

        public boolean canCreateAsOne() {
            return verdict == Verdict.SINGLE_TRUCK;
        }

        /** Köməkçi (AI) üçün mətn. Flot sayları müştəriyə deyilmir (bax: sistem təlimatı). */
        public String toText() {
            StringBuilder sb = new StringBuilder("NƏTİCƏ: ").append(switch (verdict) {
                case SINGLE_TRUCK -> "BİR MAŞINA SIĞIR";
                case SPLIT -> "BÖLMƏK LAZIMDIR: " + parts.size() + " maşın eyni vaxtda";
                case MULTI_TRIP -> "BÖLMƏK LAZIMDIR: " + (parts.size() / trips) + " maşın × " + trips + " reys = " + parts.size() + " sifariş";
                case IMPOSSIBLE -> "FLOTUMUZLA MÜMKÜN DEYİL";
                case INVALID -> "MƏLUMAT SƏHVDİR, DƏQİQLƏŞDİR";
            }).append('\n');
            if (verdict == Verdict.SPLIT || verdict == Verdict.MULTI_TRIP) {
                sb.append("Təklif olunan bölgü (create_order-da parts kimi göndər):\n");
                for (Part p : parts) {
                    sb.append("  ").append(p.index()).append(") ").append(p.truckType()).append(" — ")
                            .append(fmt(p.tons())).append(" t");
                    if (p.volumeM3() != null) sb.append(", ").append(fmt(p.volumeM3())).append(" m3");
                    sb.append('\n');
                }
            }
            if (maxTonsPerTruck > 0) sb.append("Bir maşının maks. yükü (bu yük üçün): ").append(fmt(maxTonsPerTruck)).append(" t\n");
            if (!problems.isEmpty()) sb.append("Problemlər:\n").append(bullets(problems));
            if (!warnings.isEmpty()) sb.append("Xəbərdarlıqlar:\n").append(bullets(warnings));
            if (!options.isEmpty()) sb.append("Müştəriyə təklif et:\n").append(bullets(options));
            if (!fleet.isEmpty()) {
                sb.append("Flot (DAXİLİ — maşın sayını və nömrələri müştəriyə demə):\n");
                fleet.forEach((t, d) -> sb.append("  ").append(t).append(": ").append(d).append('\n'));
            }
            return sb.toString();
        }

        private static String bullets(List<String> l) {
            StringBuilder b = new StringBuilder();
            l.forEach(x -> b.append("  - ").append(x).append('\n'));
            return b.toString();
        }
    }

    static final Map<CargoType, String> CARGO_AZ = Map.of(
            CargoType.DRY_GOODS, "Quru yük (qutu, palet, kisə, mebel, qablaşdırılmış məhsul)",
            CargoType.FROZEN_FOOD, "Soyuq zəncir (dondurulmuş və soyudulmuş qida, dərman)",
            CargoType.LIQUID, "Açıq maye (sistern: yanacaq, yağ, su, kimyəvi maye)",
            CargoType.CONTAINER, "Konteyner (20 və 40 fut)",
            CargoType.HEAVY_MACHINERY, "Ağır texnika və uzun yük (texnika, dəzgah, armatur, boru)",
            CargoType.BULK_MATERIAL, "Tökmə yük (qum, çınqıl, torpaq, tikinti materialı)");
    static final Map<TruckType, String> TRUCK_AZ = Map.of(
            TruckType.TENT, "tentli", TruckType.REFRIGERATED, "soyuducu", TruckType.TANKER, "sistern",
            TruckType.CONTAINER, "konteyner daşıyan", TruckType.FLATBED, "platforma", TruckType.BOX, "furqon",
            TruckType.DUMP, "özüboşaldan");

    /**
     * Müştəriyə göstərilə bilən imkanlar kataloqu: hansı yükləri, hansı həddə qədər daşıyırıq.
     * Maşın sayı, nömrə, sürücü YOXDUR (biznes məlumatı); yalnız imkanlar. Flot dəyişəndə özü yenilənir.
     */
    public String catalog(String adrPolicy) {
        List<Truck> fleet = realisticFleet().stream().filter(t -> t.getStatus() != TruckStatus.MAINTENANCE).toList();
        StringBuilder sb = new StringBuilder("XİDMƏT KATALOQU (müştəriyə göstərmək olar):\n");
        List<String> missing = new ArrayList<>();
        for (CargoType ct : CargoType.values()) {
            Set<String> allowed = Set.copyOf(ct.truckTypeNames());
            List<Truck> ts = fleet.stream().filter(t -> allowed.contains(t.getType().name())).toList();
            String name = CARGO_AZ.getOrDefault(ct, ct.name());
            if (ts.isEmpty()) {
                missing.add(name);
                continue;
            }
            sb.append("• ").append(name).append(" [").append(ct.name()).append("]\n");
            sb.append("    maşın: ").append(String.join(", ", ts.stream().map(t -> TRUCK_AZ.getOrDefault(t.getType(), t.getType().name()))
                    .distinct().toList())).append('\n');
            double lo = ts.stream().mapToDouble(Truck::getCapacityTons).min().orElse(0), hi = maxCap(ts);
            sb.append("    bir maşına: ").append(lo == hi ? fmt(hi) + " t-a qədər" : fmt(lo) + "–" + fmt(hi) + " t");
            double v = ts.stream().mapToDouble(t -> nz(t.getVolumeM3())).max().orElse(0);
            if (v > 0) sb.append(", həcm ").append(fmt(v)).append(" m3-ə qədər");
            double l = ts.stream().mapToDouble(t -> nz(t.getBodyLengthM())).max().orElse(0);
            if (l > 0) sb.append(", ən uzun yük ").append(fmt(l)).append(" m");
            sb.append('\n');
            List<Truck> cold = ts.stream().filter(t -> t.getTempMin() != null && t.getTempMax() != null).toList();
            if (!cold.isEmpty()) {
                sb.append("    temperatur: ").append(fmt(cold.stream().mapToDouble(Truck::getTempMin).min().orElse(0)))
                        .append(" … ").append(fmt(cold.stream().mapToDouble(Truck::getTempMax).max().orElse(0))).append(" °C\n");
            }
            if (ts.stream().anyMatch(Truck::isAdrCertified)) sb.append("    təhlükəli yük (ADR): mümkündür\n");
            if (ts.stream().anyMatch(t -> t.getType() == TruckType.FLATBED)) {
                sb.append("    platformada parça hündürlüyü ≤ ").append(fmt(FLATBED_MAX_PIECE_HEIGHT)).append(" m\n");
            }
        }
        if (!missing.isEmpty()) sb.append("Hazırda öz maşınımızla daşımadığımız: ").append(String.join("; ", missing))
                .append(" — partnyor vasitəsilə, dispetçer əlaqə saxlayar\n");
        boolean anyAdr = fleet.stream().anyMatch(Truck::isAdrCertified);
        sb.append("Təhlükəli yük (ADR): ").append(anyAdr ? adrPolicy : "hazırda ADR sertifikatlı maşınımız yoxdur — partnyor vasitəsilə").append('\n');
        sb.append("Ümumi: böyük həcmlər bir neçə maşına/reysə bölünür; ərazi — Azərbaycan daxili (71 şəhər/rayon mərkəzi, Naxçıvan tranzitlə); "
                + "ölkə xaricinə daşıma dispetçer vasitəsilə; qadağan: insan, canlı heyvan, silah/sursat, narkotik, nağd pul.\n");
        return sb.toString();
    }

    /** Hazırda boş (FREE) və bu yükə tipcə uyğun maşın sayı — təcili sifarişlər üçün */
    public long freeNow(CargoType cargoType, boolean hazardous) {
        if (cargoType == null) return 0;
        Set<String> allowed = Set.copyOf(cargoType.truckTypeNames());
        return realisticFleet().stream()
                .filter(t -> t.getStatus() == TruckStatus.FREE && allowed.contains(t.getType().name()))
                .filter(t -> !hazardous || t.isAdrCertified())
                .count();
    }

    public Plan plan(Request r) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> options = new ArrayList<>();

        // ---------------------------------------------------------- 1. absurd / səhv məlumat
        if (r.cargoType() == null) problems.add("Yükün növü məlum deyil");
        if (!(r.tons() > 0)) problems.add("Çəki 0 və ya mənfi ola bilməz");
        if (r.volumeM3() != null && r.volumeM3() <= 0) problems.add("Həcm 0 və ya mənfi ola bilməz");
        if (r.tempMin() != null && r.tempMax() != null && r.tempMin() > r.tempMax()) {
            problems.add("Minimum temperatur maksimumdan böyükdür (" + fmt(r.tempMin()) + " > " + fmt(r.tempMax()) + ")");
        }
        if (positive(r.heaviestPieceTons()) && r.heaviestPieceTons() > r.tons() + 1e-9) {
            problems.add("Ən ağır parça (" + fmt(r.heaviestPieceTons()) + " t) ümumi çəkidən (" + fmt(r.tons()) + " t) böyükdür");
        }
        for (Double d : new Double[]{r.pieceLengthM(), r.pieceWidthM(), r.pieceHeightM()}) {
            if (d != null && (d <= 0 || d > 100)) {
                problems.add("Parçanın ölçüsü real deyil: " + fmt(d) + " m");
                break;
            }
        }
        if (!problems.isEmpty()) return new Plan(Verdict.INVALID, List.of(), 0, 0, problems, warnings, options, Map.of());

        if (r.tons() < 0.05) warnings.add("Çəki çox kiçikdir (" + fmt(r.tons() * 1000) + " kq): yəqin ki, kuryer/kiçik furqon kifayətdir — dəqiqləşdir");
        if (r.tons() > 2000) warnings.add("Çəki qeyri-adi böyükdür (" + fmt(r.tons()) + " t): vahid səhv ola bilər (kq / ton) — dəqiqləşdir");
        if (positive(r.volumeM3())) {
            double density = r.tons() / r.volumeM3();
            if (density > 8) warnings.add("Sıxlıq " + fmt(density) + " t/m3: poladdan ağırdır, çəki və ya həcm səhvdir — dəqiqləşdir");
            if (density < 0.02) warnings.add("Sıxlıq çox aşağıdır (" + fmt(density) + " t/m3): həcm və ya çəki səhv ola bilər — dəqiqləşdir");
        }
        if (r.cargoType() == CargoType.FROZEN_FOOD && r.tempMin() == null && r.tempMax() == null) {
            warnings.add("Soyuq zəncir yükü üçün temperatur aralığı deyilməyib — soruş");
        }
        if (r.hazardous()) warnings.add("Təhlükəli yük: UN nömrəsini soruş, ADR sertifikatlı maşın lazımdır");

        // ---------------------------------------------------------- 2. uyğun maşınlar (filtr-filtr, səbəbi bilmək üçün)
        Set<String> allowed = Set.copyOf(r.cargoType().truckTypeNames());
        List<Truck> fleetAll = realisticFleet();
        List<Truck> ofType = fleetAll.stream().filter(t -> allowed.contains(t.getType().name())).toList();
        Map<TruckType, String> fleet = describe(ofType);

        if (ofType.isEmpty()) {
            problems.add("Flotda bu yük üçün uyğun tipdə maşın yoxdur (lazım olan: " + String.join(", ", allowed) + ")");
            options.add("Yükü partnyor daşıyıcı ilə təşkil etmək: dispetçer müştəri ilə əlaqə saxlayacaq");
            return new Plan(Verdict.IMPOSSIBLE, List.of(), 0, 0, problems, warnings, options, fleet);
        }

        List<Truck> ready = ofType.stream().filter(t -> t.getStatus() != TruckStatus.MAINTENANCE).toList();
        if (ready.isEmpty()) {
            problems.add("Bu tipdə bütün maşınlar hazırda təmirdədir");
            options.add("Sifarişi qəbul edib dispetçerə ötürmək: maşın təmirdən çıxanda təyin olunacaq");
            return new Plan(Verdict.IMPOSSIBLE, List.of(), 0, 0, problems, warnings, options, fleet);
        }

        // Hər şərt ayrıca yoxlanılır: biri bütün maşınları kənarlaşdırsa da, qalan şərtlər də diaqnoz üçün yoxlanır
        // (məs. transformator həm hündür, həm ağırdır — müştəriyə hər iki səbəb deyilsin).
        List<Truck> c = ready;
        boolean blocked = false;
        if (r.hazardous()) {
            List<Truck> next = c.stream().filter(Truck::isAdrCertified).toList();
            if (next.isEmpty()) {
                blocked = true;
                problems.add("Flotda bu tipdə ADR (təhlükəli yük) sertifikatlı maşın yoxdur");
                options.add("ADR sertifikatlı partnyor daşıyıcı (dispetçer əlaqə saxlayacaq)");
            } else c = next;
        }
        if (r.tempMin() != null || r.tempMax() != null) {
            List<Truck> next = c.stream().filter(t -> tempOk(t, r)).toList();
            if (next.isEmpty()) {
                blocked = true;
                problems.add("Bu temperatur aralığını (" + range(r.tempMin(), r.tempMax()) + " °C) saxlaya bilən maşın yoxdur"
                        + tempRange(c));
                options.add("Temperatur tələbini dəqiqləşdirmək (məhsul üçün həqiqətən bu qədər lazımdırmı?)");
                options.add("Lazımi rejimli partnyor soyuducu maşın (dispetçer əlaqə saxlayacaq)");
            } else c = next;
        }
        boolean dims = positive(r.pieceLengthM()) || positive(r.pieceWidthM()) || positive(r.pieceHeightM());
        if (dims) {
            List<Truck> next = c.stream().filter(t -> fits(t, r)).toList();
            if (next.isEmpty()) {
                blocked = true;
                problems.add("Ən böyük parça (" + dims(r) + ") heç bir maşına sığmır" + maxBody(c));
                options.add("Qabaritdən kənar yük: xüsusi trall və yol polisi icazəsi — partnyor daşıyıcı ilə");
                options.add("Yük sökülə və ya kəsilə bilirsə (məs. 12 m-lik hissələr), yeni ölçülərlə yenidən yoxlamaq");
            } else {
                c = next;
                if (c.stream().anyMatch(t -> t.getBodyLengthM() == null || t.getBodyWidthM() == null)) {
                    warnings.add("Bəzi maşınların kuzov ölçüləri sistemdə yazılmayıb: ölçü yoxlaması tam deyil, dispetçer təsdiqləsin");
                }
            }
        }
        double heaviest = !r.divisible() ? r.tons() : (positive(r.heaviestPieceTons()) ? r.heaviestPieceTons() : 0);
        if (heaviest > 0) {
            List<Truck> next = c.stream().filter(t -> t.getCapacityTons() >= heaviest).toList();
            if (next.isEmpty()) {
                blocked = true;
                problems.add("Bölünməyən parça (" + fmt(heaviest) + " t) ən güclü uyğun maşından ağırdır (maks. " + fmt(maxCap(c)) + " t)");
                options.add("Ağır yük (trall/modul platforma) — partnyor daşıyıcı, yol icazəsi ilə");
            } else c = next;
        }
        if (blocked) {
            return new Plan(Verdict.IMPOSSIBLE, List.of(), 0, maxCap(ready), problems, warnings, options, fleet);
        }

        // ---------------------------------------------------------- 3. bölgü (çəki və həcm)
        double maxCap = maxCap(c);
        List<Truck> bySize = c.stream().sorted(Comparator.comparingDouble(Truck::getCapacityTons).reversed()
                .thenComparing(t -> t.getVolumeM3() == null ? 0 : t.getVolumeM3(), Comparator.reverseOrder())).toList();

        if (fraction(bySize.get(0), r) >= 1 - 1e-9) {
            return new Plan(Verdict.SINGLE_TRUCK, List.of(new Part(1, bySize.get(0).getType(), r.tons(), r.volumeM3())),
                    1, maxCap, problems, warnings, options, fleet);
        }
        if (!r.divisible()) {
            problems.add("Yük bölünmür, amma həcmi bir maşına sığmır");
            options.add("Xüsusi daşıma (partnyor) və ya yükün bölünə biləcəyini dəqiqləşdirmək");
            return new Plan(Verdict.IMPOSSIBLE, List.of(), 0, maxCap, problems, warnings, options, fleet);
        }

        // Ən ağır parça məlumdursa: bölgü bütöv parçalarla (22 t-luq parçanı 20 t-a bölmək olmaz)
        if (positive(r.heaviestPieceTons()) && r.heaviestPieceTons() < r.tons()) {
            return pieceSplit(bySize, r, maxCap, problems, warnings, options, fleet);
        }

        // Eyni vaxtda neçə maşın: böyükdən kiçiyə dolduruq
        List<Truck> used = new ArrayList<>();
        double covered = 0;
        for (Truck t : bySize) {
            if (covered >= 1 - 1e-9 || used.size() >= MAX_PARTS) break;
            used.add(t);
            covered += fraction(t, r);
        }
        int trips = covered >= 1 - 1e-9 ? 1 : (int) Math.ceil(1 / covered);
        List<Part> parts = split(used, r, trips);

        if (trips > 1) {
            warnings.add("Bütün uyğun maşınlar birlikdə yükü bir reysdə daşıya bilmir: " + trips + " reys lazımdır");
            options.add(used.size() + " maşın × " + trips + " reys = " + parts.size() + " sifariş (bir neçə günə bölmək)");
            options.add("Qalan hissə üçün partnyor daşıyıcı (daha tez)");
        } else {
            options.add(parts.size() + " ayrı sifariş, eyni vaxtda " + parts.size() + " maşın (hər hissə ayrıca izlənir)");
            if (parts.size() > 1) options.add("Və ya daha az maşınla bir neçə reys (daha ucuz ola bilər, daha gec çatar)");
        }
        if (used.size() >= MAX_PARTS) warnings.add("Çox böyük həcm: " + MAX_PARTS + "-dən çox maşın — dispetçer ayrıca planlasın");
        return new Plan(trips > 1 ? Verdict.MULTI_TRIP : Verdict.SPLIT, parts, trips, maxCap, problems, warnings, options, fleet);
    }

    // ------------------------------------------------------------------ köməkçilər

    /** Bir maşının yükün neçə hissəsini apara bildiyi (çəki və həcm üzrə ən sıxıcı olan). */
    static double fraction(Truck t, Request r) {
        double f = t.getCapacityTons() / r.tons();
        if (positive(r.volumeM3()) && positive(t.getVolumeM3())) f = Math.min(f, t.getVolumeM3() / r.volumeM3());
        return f;
    }

    /**
     * Hər reysdə yük maşınlara tutumuna mütənasib paylanır (hamısı bərabər dolur, heç biri həddi keçmir).
     * Hər reys × hər maşın = ayrıca sifariş. Yuvarlaqlaşdırma qalığı sonuncu hissəyə düşür ki, cəm dəqiq olsun.
     */
    private static List<Part> split(List<Truck> used, Request r, int trips) {
        double sumF = used.stream().mapToDouble(t -> fraction(t, r)).sum();
        List<Part> parts = new ArrayList<>();
        double leftT = r.tons();
        Double leftV = r.volumeM3();
        int n = used.size() * trips, idx = 0;
        for (int k = 0; k < trips; k++) {
            for (Truck t : used) {
                idx++;
                boolean last = idx == n;
                double share = fraction(t, r) / sumF / trips;   // bütün yükün bu hissəsi
                double tons = last ? round1(leftT) : round1(r.tons() * share);
                Double vol = leftV == null ? null : (last ? round1(leftV) : round1(r.volumeM3() * share));
                parts.add(new Part(idx, t.getType(), tons, vol));
                leftT -= tons;
                if (leftV != null) leftV -= vol;
            }
        }
        return parts;
    }

    /**
     * Parça-parça bölgü: yük "ən ağır parça" ölçülü bütöv parçalardan ibarət sayılır (qalıq — sonuncu, yüngül parça).
     * Hər maşın tutumuna sığan qədər bütöv parça götürür; bütün maşınlar dolanda növbəti reys başlayır.
     */
    private Plan pieceSplit(List<Truck> bySize, Request r, double maxCap, List<String> problems, List<String> warnings,
                            List<String> options, Map<TruckType, String> fleet) {
        double piece = r.heaviestPieceTons();
        int pieces = (int) Math.ceil(r.tons() / piece - 1e-9);
        double lastPiece = r.tons() - piece * (pieces - 1);
        List<Part> parts = new ArrayList<>();
        int left = pieces, trips = 0;
        while (left > 0 && parts.size() < MAX_PARTS) {
            trips++;
            for (Truck t : bySize) {
                if (left == 0 || parts.size() >= MAX_PARTS) break;
                int fit = (int) Math.floor(t.getCapacityTons() / piece + 1e-9);
                int take = Math.min(fit, left);
                if (take <= 0) continue;
                left -= take;
                double tons = left == 0 ? piece * (take - 1) + lastPiece : piece * take;
                parts.add(new Part(parts.size() + 1, t.getType(), round1(tons), null));
            }
        }
        if (left > 0) warnings.add("Çox böyük həcm: " + MAX_PARTS + "-dən çox reys — dispetçer ayrıca planlasın");
        if (parts.size() == 1) {
            return new Plan(Verdict.SINGLE_TRUCK, parts, 1, maxCap, problems, warnings, options, fleet);
        }
        warnings.add(pieces + " parça (hər biri ~" + fmt(piece) + " t): hər maşın yalnız bütöv parça daşıyır");
        if (trips > 1) {
            options.add(parts.size() + " reys (eyni maşınlar bir neçə dəfə gedir) — bir neçə günə bölmək");
            options.add("Daha tez: əlavə maşın üçün partnyor daşıyıcı");
        } else {
            options.add(parts.size() + " ayrı sifariş, eyni vaxtda " + parts.size() + " maşın");
        }
        return new Plan(trips > 1 ? Verdict.MULTI_TRIP : Verdict.SPLIT, parts, trips, maxCap, problems, warnings, options, fleet);
    }

    private static boolean tempOk(Truck t, Request r) {
        if (r.tempMin() == null && r.tempMax() == null) return true;
        if (t.getTempMin() == null || t.getTempMax() == null) return false;
        return (r.tempMin() == null || t.getTempMin() <= r.tempMin())
                && (r.tempMax() == null || t.getTempMax() >= r.tempMax());
    }

    /** Parça kuzova sığırmı (üfüqi müstəvidə 90° döndərmək olar). Ölçüsü yazılmayan maşın "bəlkə" sayılır. */
    static boolean fits(Truck t, Request r) {
        double l = nz(r.pieceLengthM()), w = nz(r.pieceWidthM()), h = nz(r.pieceHeightM());
        double big = Math.max(l, w), small = Math.min(l, w);
        boolean flatbed = t.getType() == TruckType.FLATBED;
        if (t.getBodyLengthM() == null || t.getBodyWidthM() == null) {
            // Ölçüsü yazılmayan maşın "bəlkə" sayılır, amma yol qaydasından böyük parça heç bir adi maşına sığmır
            if (big > LEGAL_MAX_BODY_LENGTH + 1e-9 || small > (flatbed ? FLATBED_MAX_PIECE_WIDTH : LEGAL_MAX_WIDTH) + 1e-9) return false;
        }
        if (t.getBodyLengthM() != null && t.getBodyWidthM() != null) {
            double bodyBig = Math.max(t.getBodyLengthM(), t.getBodyWidthM());
            double bodySmall = Math.min(t.getBodyLengthM(), t.getBodyWidthM());
            double widthLimit = flatbed ? Math.max(bodySmall, FLATBED_MAX_PIECE_WIDTH) : bodySmall;
            if (big > bodyBig + 1e-9 || small > widthLimit + 1e-9) return false;
        }
        double heightLimit = flatbed ? FLATBED_MAX_PIECE_HEIGHT : (t.getBodyHeightM() == null ? Double.MAX_VALUE : t.getBodyHeightM());
        return h <= heightLimit + 1e-9;
    }

    private static Map<TruckType, String> describe(List<Truck> list) {
        Map<TruckType, List<Truck>> byType = new LinkedHashMap<>();
        list.forEach(t -> byType.computeIfAbsent(t.getType(), k -> new ArrayList<>()).add(t));
        Map<TruckType, String> out = new LinkedHashMap<>();
        byType.forEach((type, ts) -> {
            long repair = ts.stream().filter(t -> t.getStatus() == TruckStatus.MAINTENANCE).count();
            long free = ts.stream().filter(t -> t.getStatus() == TruckStatus.FREE).count();
            StringBuilder d = new StringBuilder().append(ts.size()).append(" maşın (boş ").append(free)
                    .append(repair > 0 ? ", təmirdə " + repair : "").append("), maks. ").append(fmt(maxCap(ts))).append(" t");
            double l = ts.stream().mapToDouble(t -> nz(t.getBodyLengthM())).max().orElse(0);
            double w = ts.stream().mapToDouble(t -> nz(t.getBodyWidthM())).max().orElse(0);
            double h = ts.stream().mapToDouble(t -> nz(t.getBodyHeightM())).max().orElse(0);
            double v = ts.stream().mapToDouble(t -> nz(t.getVolumeM3())).max().orElse(0);
            if (l > 0) d.append(", kuzov maks. ").append(fmt(l)).append("×").append(fmt(w))
                    .append(h > 0 ? "×" + fmt(h) : (type == TruckType.FLATBED ? " (açıq, parça hündürlüyü ≤ " + fmt(FLATBED_MAX_PIECE_HEIGHT) + ")" : "")).append(" m");
            if (v > 0) d.append(", ").append(fmt(v)).append(" m3");
            long adr = ts.stream().filter(Truck::isAdrCertified).count();
            if (adr > 0) d.append(", ADR: ").append(adr);
            ts.stream().filter(t -> t.getTempMin() != null && t.getTempMax() != null).findFirst()
                    .ifPresent(t -> d.append(", temperatur ").append(fmt(t.getTempMin())).append("…").append(fmt(t.getTempMax())).append(" °C"));
            out.put(type, d.toString());
        });
        return out;
    }

    private static String maxBody(List<Truck> ts) {
        Truck best = ts.stream().filter(t -> t.getBodyLengthM() != null)
                .max(Comparator.comparingDouble(Truck::getBodyLengthM)).orElse(null);
        return best == null ? "" : " (ən uzun kuzov: " + fmt(best.getBodyLengthM()) + "×" + fmt(nz(best.getBodyWidthM()))
                + (best.getType() == TruckType.FLATBED ? "" : "×" + fmt(nz(best.getBodyHeightM()))) + " m)";
    }

    private static String tempRange(List<Truck> ts) {
        double lo = ts.stream().filter(t -> t.getTempMin() != null).mapToDouble(Truck::getTempMin).min().orElse(Double.NaN);
        double hi = ts.stream().filter(t -> t.getTempMax() != null).mapToDouble(Truck::getTempMax).max().orElse(Double.NaN);
        return Double.isNaN(lo) ? "" : " (bizim soyuducular: " + fmt(lo) + "…" + fmt(hi) + " °C)";
    }

    private static double maxCap(List<Truck> ts) {
        return ts.stream().mapToDouble(Truck::getCapacityTons).max().orElse(0);
    }

    private static String dims(Request r) {
        return fmt(nz(r.pieceLengthM())) + "×" + fmt(nz(r.pieceWidthM())) + "×" + fmt(nz(r.pieceHeightM())) + " m";
    }

    private static String range(Double a, Double b) {
        return (a == null ? "?" : fmt(a)) + "…" + (b == null ? "?" : fmt(b));
    }

    private static boolean positive(Double d) {
        return d != null && d > 0;
    }

    private static double nz(Double d) {
        return d == null ? 0 : d;
    }

    private static double round1(double d) {
        return Math.round(d * 10) / 10.0;
    }

    public static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.1f", d);
    }

    /**
     * Bazada səhv daxil edilmiş maşınlar (məs. 100 000 000 t, 45 m kuzov) müştəriyə yalan imkan kimi
     * göstərilməsin: real həddən kənar maşın plan və kataloqda nəzərə alınmır, logda xəbərdarlıq yazılır.
     */
    private List<Truck> realisticFleet() {
        List<Truck> out = new ArrayList<>();
        for (Truck t : trucks.findAll()) {
            String why = unrealistic(t);
            if (why == null) out.add(t);
            else log.warn("Maşın {} plana daxil edilmədi: {} (dispetçer panelində düzəldin)", t.getPlate(), why);
        }
        return out;
    }

    static String unrealistic(Truck t) {
        if (t.getCapacityTons() < 0.5 || t.getCapacityTons() > 60) return "tonnaj " + t.getCapacityTons();
        if (t.getBodyLengthM() != null && t.getBodyLengthM() > 20) return "kuzov uzunluğu " + t.getBodyLengthM() + " m";
        if (t.getBodyWidthM() != null && t.getBodyWidthM() > 3.5) return "kuzov eni " + t.getBodyWidthM() + " m";
        if (t.getBodyHeightM() != null && t.getBodyHeightM() > 4.5) return "kuzov hündürlüyü " + t.getBodyHeightM() + " m";
        if (t.getVolumeM3() != null && t.getVolumeM3() > 150) return "həcm " + t.getVolumeM3() + " m³";
        return null;
    }
}
