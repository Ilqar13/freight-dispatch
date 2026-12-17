package az.freight.service;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.scale.MemoryHitCounter;
import az.freight.service.GpsGuard.Verdict;
import az.freight.service.assistant.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class GpsGuardTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-14T08:00:00Z"));
    private final GpsGuard guard = new GpsGuard(new MemoryHitCounter(clock), clock, 200);

    private Verdict at(double lat, double lon) {
        return guard.check(7L, lat, lon).verdict();
    }

    private void wait(Duration d) {
        clock.advance(d);
    }

    @Test
    void firstFixIsAlwaysAccepted() {
        // dispetçerin əl ilə qoyduğu yer əsas götürülmür: sürücünün ilk nöqtəsi harada olsa da qəbul
        assertThat(at(39.21, 45.41)).isEqualTo(Verdict.ACCEPT);
    }

    @Test
    void moreThanOneUpdatePerSecondIsDropped() {
        assertThat(at(40.40, 49.85)).isEqualTo(Verdict.ACCEPT);
        assertThat(at(40.4001, 49.8501)).isEqualTo(Verdict.THROTTLED);
        wait(Duration.ofSeconds(2));
        assertThat(at(40.4002, 49.8502)).isEqualTo(Verdict.ACCEPT);
    }

    @Test
    void realisticDrivingIsAccepted() {
        assertThat(at(40.40, 49.85)).isEqualTo(Verdict.ACCEPT);
        wait(Duration.ofMinutes(10));
        // ~13 km / 10 dəq ≈ 80 km/saat
        assertThat(at(40.45, 49.99)).isEqualTo(Verdict.ACCEPT);
    }

    @Test
    void impossibleJumpIsRejected() {
        assertThat(at(40.40, 49.85)).isEqualTo(Verdict.ACCEPT);   // Bakı
        wait(Duration.ofSeconds(30));
        GpsGuard.Result r = guard.check(7L, 39.21, 45.41);         // Naxçıvan, 30 saniyə sonra
        assertThat(r.verdict()).isEqualTo(Verdict.REJECTED);
        assertThat(r.speedKmh()).isGreaterThan(200);
    }

    @Test
    void smallJitterIsNeverRejected() {
        assertThat(at(40.40, 49.85)).isEqualTo(Verdict.ACCEPT);
        wait(Duration.ofSeconds(1));
        // 500 m / 1 s = 1800 km/saat, amma 1 km-dən azdır: GPS titrəməsi
        assertThat(at(40.4045, 49.85)).isEqualTo(Verdict.ACCEPT);
    }

    @Test
    void consistentNewLocationIsAcceptedAfterThreeStrikes() {
        assertThat(at(40.40, 49.85)).isEqualTo(Verdict.ACCEPT);   // səhv nöqtə (məs. GPS xətası)
        wait(Duration.ofSeconds(5));
        assertThat(at(40.68, 46.36)).isEqualTo(Verdict.REJECTED); // Gəncə
        wait(Duration.ofSeconds(5));
        assertThat(at(40.681, 46.361)).isEqualTo(Verdict.REJECTED);
        wait(Duration.ofSeconds(5));
        assertThat(at(40.682, 46.362)).isEqualTo(Verdict.ACCEPTED_AFTER_JUMP);
        wait(Duration.ofSeconds(5));
        assertThat(at(40.683, 46.363)).isEqualTo(Verdict.ACCEPT);  // artıq yeni yer əsasdır
    }

    @Test
    void scatteredJumpsNeverWin() {
        assertThat(at(40.40, 49.85)).isEqualTo(Verdict.ACCEPT);
        double[][] fakes = {{40.68, 46.36}, {39.21, 45.41}, {41.19, 47.17}, {38.75, 48.85}};
        for (double[] f : fakes) {
            wait(Duration.ofSeconds(5));
            assertThat(at(f[0], f[1])).isEqualTo(Verdict.REJECTED);
        }
    }
}
