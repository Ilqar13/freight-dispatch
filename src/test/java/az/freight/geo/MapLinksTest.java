package az.freight.geo;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Google Maps linkləri: koordinat oxunur, qısa link yalnız Google daxilində açılır (saxta "şəbəkə" ilə). */
class MapLinksTest {

    private final MapLinks offline = MapLinks.offline();

    private static MapLinks.Point point(Optional<MapLinks.Resolved> r) {
        return r.orElseThrow().point();
    }

    @Test
    void longLinksAndPlainCoordinatesNeedNoNetwork() {
        // Yer kartının nöqtəsi (!3d/!4d) xəritə mərkəzindən (@) üstündür
        assertThat(point(offline.resolve("https://www.google.com/maps/place/Muzey/@40.3700,49.8350,17z/data=!3m1!4b1!4m6!3m5!8m2!3d40.3712345!4d49.8371234")))
                .isEqualTo(new MapLinks.Point(40.3712345, 49.8371234));
        assertThat(point(offline.resolve("https://maps.google.com/?q=40.4093,49.8671"))).isEqualTo(new MapLinks.Point(40.4093, 49.8671));
        assertThat(point(offline.resolve("https://www.google.com/maps/search/40.39,+49.86?entry=tts"))).isEqualTo(new MapLinks.Point(40.39, 49.86));
        assertThat(point(offline.resolve("https://www.google.com/maps/@40.3953,49.8822,15z"))).isEqualTo(new MapLinks.Point(40.3953, 49.8822));
        assertThat(point(offline.resolve("40.3953, 49.8822"))).isEqualTo(new MapLinks.Point(40.3953, 49.8822));
        assertThat(point(offline.resolve("buradan götürün: https://maps.google.com/maps?q=40.41000,49.95000&z=16 sağ olun")))
                .isEqualTo(new MapLinks.Point(40.41, 49.95));
    }

    @Test
    void nonGoogleLinksAndNumbersAreIgnored() {
        assertThat(MapLinks.looksLikeLink("https://evil.com/maps/@40.1,49.1")).isFalse();
        assertThat(offline.resolve("https://evil.com/maps/@40.1,49.1")).isEmpty();
        assertThat(MapLinks.looksLikeLink("1.5, 2.5")).isFalse();
        assertThat(MapLinks.looksLikeLink("salam")).isFalse();
        assertThat(MapLinks.looksLikeLink(null)).isFalse();
        assertThat(offline.resolve("0.000, 0.000")).isEmpty();
        assertThat(offline.resolve("")).isEmpty();
        assertThat(MapLinks.allowedHost("maps.app.goo.gl.evil.com")).isFalse();
    }

    @Test
    void linkWithOnlyPlaceNameReturnsTheName() {
        var r = offline.resolve("https://maps.google.com/?q=G%C9%99nclik+Mall,+Bak%C4%B1&ftid=0x1:0x2").orElseThrow();
        assertThat(r.point()).isNull();
        assertThat(r.query()).isEqualTo("Gənclik Mall, Bakı");
    }

    @Test
    void shortLinkFollowsOnlyGoogleRedirects() {
        List<String> asked = new ArrayList<>();
        MapLinks net = new MapLinks(true, u -> {
            asked.add(u.toString());
            return u.getHost().equals("maps.app.goo.gl") ? Optional.of("https://maps.google.com/?q=40.5,49.9&entry=gps") : Optional.empty();
        });
        assertThat(point(net.resolve("https://maps.app.goo.gl/AbCdEf123?g_st=iw"))).isEqualTo(new MapLinks.Point(40.5, 49.9));
        assertThat(asked).containsExactly("https://maps.app.goo.gl/AbCdEf123?g_st=iw");
        // Keş: ikinci dəfə sorğu yoxdur
        net.resolve("https://maps.app.goo.gl/AbCdEf123?g_st=iw");
        assertThat(asked).hasSize(1);

        // Google-dan kənara (məs. bulud metadata ünvanına) yönləndirmə izlənmir
        List<URI> evilAsked = new ArrayList<>();
        MapLinks evil = new MapLinks(true, u -> {
            evilAsked.add(u);
            return Optional.of("http://169.254.169.254/latest/meta-data/");
        });
        assertThat(evil.resolve("https://maps.app.goo.gl/x1")).isEmpty();
        assertThat(evilAsked).hasSize(1);

        // http (şifrəsiz) qısa link açılmır; şəbəkə xətası boş qaytarır
        MapLinks failing = new MapLinks(true, u -> { throw new IllegalStateException("timeout"); });
        assertThat(failing.resolve("http://maps.app.goo.gl/x2")).isEmpty();
        assertThat(failing.resolve("https://maps.app.goo.gl/x3")).isEmpty();
        // Şəbəkə söndürülübsə qısa link açılmır
        assertThat(new MapLinks(false, u -> Optional.of("https://maps.google.com/?q=40.5,49.9")).resolve("https://maps.app.goo.gl/x4")).isEmpty();
    }

    @Test
    void shortLinkToNamedPlaceGivesTheName() {
        MapLinks net = new MapLinks(true, u -> u.getHost().equals("maps.app.goo.gl")
                ? Optional.of("https://maps.google.com/?q=Port+Baku+Mall&ftid=0x40")
                : Optional.of("https://www.google.com/maps?q=Port+Baku+Mall"));
        var r = net.resolve("https://maps.app.goo.gl/xyz").orElseThrow();
        assertThat(r.point()).isNull();
        assertThat(r.query()).isEqualTo("Port Baku Mall");
    }

    @Test
    void placeLinkWithoutCoordinatesIsReadFromThePage() {
        // Qısa link → yer kartı (yalnız ad və ftid) → səhifədəki xəritə önizləməsinin mərkəzi
        MapLinks net = new MapLinks(true,
                u -> u.getHost().equals("maps.app.goo.gl")
                        ? Optional.of("https://www.google.com/maps/place/Bazar/data=!4m2!3m1!1s0x40307:0x1?entry=gps") : Optional.empty(),
                u -> Optional.of("<meta content=\"https://maps.google.com/maps/api/staticmap?center=40.6309%2C48.6412&amp;zoom=15\">"));
        assertThat(point(net.resolve("https://maps.app.goo.gl/AAA?g_st=iw"))).isEqualTo(new MapLinks.Point(40.6309, 48.6412));

        assertThat(MapLinks.fromPage("var x=\"https:\\/\\/www.google.com\\/maps\\/@40.555,48.777,15z\";"))
                .contains(new MapLinks.Point(40.555, 48.777));
        assertThat(MapLinks.fromPage("window.APP_INITIALIZATION_STATE=[[[3204.5,49.8671,40.4093],[0,0,0]"))
                .contains(new MapLinks.Point(40.4093, 49.8671));
        assertThat(MapLinks.fromPage("<html>heç nə</html>")).isEmpty();
        assertThat(MapLinks.fromPage(null)).isEmpty();

        // Səhifədə də yoxdursa: yer adı ünvan axtarışına gedir
        MapLinks empty = new MapLinks(true,
                u -> u.getHost().equals("maps.app.goo.gl") ? Optional.of("https://www.google.com/maps/place/Port+Baku+Mall/data=!4m2") : Optional.empty(),
                u -> Optional.empty());
        assertThat(empty.resolve("https://maps.app.goo.gl/DDD").orElseThrow().query()).isEqualTo("Port Baku Mall");
        assertThat(MapLinks.placeName("https://www.google.com/maps/place/G%C9%99nclik+Mall/@40.4,49.8")).isEqualTo("Gənclik Mall");
    }
}
