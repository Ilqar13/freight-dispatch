package az.freight.pricing;

import az.freight.util.GeoUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * Təxmini qiymət: sabit haqq + km × yük növünün tarifi + ton × km, üstəlik xüsusi şərtlər.
 * Bölünmüş yükdə hər hissə ayrıca reysdir (sabit haqq və minimum hər birinə).
 * Xarici xidmət çağırılmır: məsafə düz xətt × yol əmsalı (sürətli və testdə sabit).
 */
@Service
public class Pricing {

    private final PricingProperties props;

    public Pricing(PricingProperties props) {
        this.props = props;
    }

    public PricingProperties props() {
        return props;
    }

    /** Sifariş məlumatları (sahələr OrderDto ilə eynidir, amma JSON/DTO-dan asılı deyil). */
    public record Input(double fromLat, double fromLon, double toLat, double toLon, String cargoType, double tons,
                        boolean hazardous, boolean fragile, boolean urgent, boolean loadingHelp, boolean unloadingHelp,
                        Double declaredValue, boolean insurance, int trips) {
    }

    public PriceQuote quote(Input in) {
        double km = Math.max(1, GeoUtils.haversineKm(in.fromLat(), in.fromLon(), in.toLat(), in.toLon()) * props.roadFactor());
        int trips = Math.max(1, in.trips());
        double rate = props.rate(in.cargoType());
        List<String> lines = new ArrayList<>();

        double perTrip = props.baseFee() + km * rate;
        lines.add(String.format(Locale.ROOT, "Reys: %s AZN sabit + %.0f km × %s AZN", fmt(props.baseFee()), km, fmt(rate)));
        double tonPart = in.tons() * km * props.perTonKm();
        if (tonPart > 0) lines.add(String.format(Locale.ROOT, "Çəki: %s t × %.0f km × %s AZN", fmt(in.tons()), km, fmt(props.perTonKm())));
        double total = perTrip * trips + tonPart;
        if (trips > 1) lines.add(trips + " reys (yük bölünür)");
        double floor = props.minPrice() * trips;
        if (total < floor) {
            total = floor;
            lines.add("Minimum qiymət: " + fmt(props.minPrice()) + " AZN / reys");
        }

        double pct = 0;
        if (in.hazardous()) { pct += props.hazardousPct(); lines.add("Təhlükəli yük (ADR): +" + fmt(props.hazardousPct()) + "%"); }
        if (in.fragile()) { pct += props.fragilePct(); lines.add("Kövrək yük: +" + fmt(props.fragilePct()) + "%"); }
        if (in.urgent()) { pct += props.urgentPct(); lines.add("Təcili: +" + fmt(props.urgentPct()) + "%"); }
        total *= 1 + pct / 100.0;

        if (in.loadingHelp()) { total += props.loadingHelp() * trips; lines.add("Yükləmədə köməkçi: +" + fmt(props.loadingHelp()) + " AZN"); }
        if (in.unloadingHelp()) { total += props.loadingHelp() * trips; lines.add("Boşaltmada köməkçi: +" + fmt(props.loadingHelp()) + " AZN"); }
        if (in.insurance() && in.declaredValue() != null && in.declaredValue() > 0) {
            double ins = in.declaredValue() * props.insurancePct() / 100.0;
            total += ins;
            lines.add("Sığorta: " + fmt(props.insurancePct()) + "% × " + fmt(in.declaredValue()) + " AZN");
        }

        double estimate = round(total);
        double spread = props.rangePct() / 100.0;
        return new PriceQuote(estimate, round(estimate * (1 - spread)), round(estimate * (1 + spread)), Math.round(km), lines);
    }

    /** 1 AZN-ə yuvarlaq (müştəriyə qəpiklə deyilmir). */
    static double round(double v) {
        return Math.round(v);
    }

    static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v);
    }
}
