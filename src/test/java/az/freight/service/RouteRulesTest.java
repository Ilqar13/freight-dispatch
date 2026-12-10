package az.freight.service;

import az.freight.service.RouteRules.Input;
import az.freight.service.RouteRules.Result;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RouteRulesTest {

    private static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 9, 16, 30, 0, 0, BAKU);
    private static final double[] BAKI = {40.4093, 49.8671};
    private static final double[] GENCE = {40.6828, 46.3606};
    private static final double[] NAXCIVAN = {39.2089, 45.4122};
    private static final double[] SUSA = {39.7581, 46.7486};
    private static final Instant TOMORROW_9 = LocalDateTime.of(2026, 12, 10, 9, 0).atZone(BAKU).toInstant();

    private static Result check(String from, double[] p, String to, double[] d, Instant pickup, Instant deliverBy, boolean urgent, long free) {
        return RouteRules.check(new Input(from, p, null, to, d, null, pickup, deliverBy, urgent, free), NOW);
    }

    @Test
    void ordinaryTripHasNoIssues() {
        Result r = check("Bakı", BAKI, "Gəncə", GENCE, TOMORROW_9, null, false, 3);
        assertThat(r.errors()).isEmpty();
        assertThat(r.warnings()).isEmpty();
        assertThat(r.roadKm()).isBetween(300.0, 450.0);
    }

    @Test
    void impossibleDeadlineIsAnError() {
        Result r = check("Bakı", BAKI, "Gəncə", GENCE, TOMORROW_9, TOMORROW_9.plusSeconds(2 * 3600), false, 3);
        assertThat(r.errors()).anyMatch(e -> e.contains("fiziki mümkün deyil"));
    }

    @Test
    void pastPickupAndReversedTimes() {
        assertThat(check("Bakı", BAKI, "Gəncə", GENCE, TOMORROW_9.minusSeconds(3 * 86400), null, false, 3).errors())
                .anyMatch(e -> e.contains("keçmişdədir"));
        assertThat(check("Bakı", BAKI, "Gəncə", GENCE, TOMORROW_9, TOMORROW_9.minusSeconds(3600), false, 3).errors())
                .anyMatch(e -> e.contains("əvvəldir"));
    }

    @Test
    void naxcivanNeedsTransitAndDispatcher() {
        Result r = check("Bakı", BAKI, "Naxçıvan", NAXCIVAN, TOMORROW_9, null, false, 3);
        assertThat(r.dispatcher()).isTrue();
        assertThat(r.warnings()).anyMatch(w -> w.contains("tranzit"));
        assertThat(r.minHours()).isGreaterThan(24);
        // Naxçıvan daxilində tranzit yoxdur
        assertThat(check("Naxçıvan", NAXCIVAN, "Naxçıvan", NAXCIVAN, TOMORROW_9, null, false, 3).warnings())
                .noneMatch(w -> w.contains("tranzit"));
    }

    @Test
    void liberatedTerritoryAndWinterMountainRoad() {
        Result r = check("Bakı", BAKI, "Şuşa", SUSA, TOMORROW_9, null, false, 3);
        assertThat(r.dispatcher()).isTrue();
        assertThat(r.warnings()).anyMatch(w -> w.contains("icazə")).anyMatch(w -> w.contains("Qışda"));
    }

    @Test
    void urgentWithoutFreeTruck() {
        Result r = check("Bakı", BAKI, "Gəncə", GENCE, null, null, true, 0);
        assertThat(r.dispatcher()).isTrue();
        assertThat(r.warnings()).anyMatch(w -> w.contains("boş maşın yoxdur"));
    }

    @Test
    void samePlaceVsCityDelivery() {
        assertThat(RouteRules.check(new Input("Bakı", BAKI, "Nərimanov", "Bakı", BAKI, "Nərimanov", TOMORROW_9, null, false, 3), NOW)
                .errors()).isNotEmpty();
        assertThat(RouteRules.check(new Input("Bakı", BAKI, "Nərimanov, Təbriz 12", "Bakı", BAKI, "Binə bazarı", TOMORROW_9, null, false, 3), NOW)
                .errors()).isEmpty();
    }

    @Test
    void holidayAndSundayWarnings() {
        Instant novruz = LocalDateTime.of(2027, 3, 21, 10, 0).atZone(BAKU).toInstant();
        assertThat(check("Bakı", BAKI, "Gəncə", GENCE, novruz, null, false, 3).warnings()).anyMatch(w -> w.contains("bayram"));
        Instant sunday = LocalDateTime.of(2026, 12, 13, 10, 0).atZone(BAKU).toInstant();
        assertThat(check("Bakı", BAKI, "Gəncə", GENCE, sunday, null, false, 3).warnings()).anyMatch(w -> w.contains("bazar"));
    }

    @Test
    void driverRestIsIncluded() {
        // 600 km ≈ 10 saat sürmə → 2 fasilə (1.5 s) + yükləmə 1 s
        assertThat(RouteRules.minHours(600)).isEqualTo(10 + 1.5 + 1);
    }
}
