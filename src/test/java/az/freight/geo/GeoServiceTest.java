package az.freight.geo;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** İnternetsiz (OSM söndürülüb): məhəllə siyahısı və şəhər mərkəzi. */
class GeoServiceTest {

    private final AreaDirectory areas = newAreas();
    private final GeoService geo = new GeoService(areas, new OsmGeocoder(false, "http://localhost:1", ""));

    private static AreaDirectory newAreas() {
        try {
            return new AreaDirectory(new ObjectMapper());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void normalizationIgnoresLettersSuffixesAndNoiseWords() {
        assertThat(Az.norm("Nərimanov rayonu")).isEqualTo("nerimanov");
        assertThat(Az.norm("ƏHMƏDLİ")).isEqualTo("ehmedli");
        assertThat(Az.stem("Əhmədlidən")).isEqualTo("ehmedli");
        assertThat(Az.stem("Gəncliyə")).isEqualTo("gencli");
        assertThat(Az.stem("Bakıxanovda")).isEqualTo("bakixanov");
    }

    @Test
    void findsAreasByNameAliasAndCaseForm() {
        assertThat(areas.find("Bakı", "Əhmədlidən")).get().extracting(AreaDirectory.Area::name).isEqualTo("Əhmədli");
        assertThat(areas.find("Bakıda", "hava limanı")).get().extracting(AreaDirectory.Area::name)
                .isEqualTo("Heydər Əliyev Hava Limanı");
        assertThat(areas.find("Bakı", "Nərimanov r.")).isPresent();
        assertThat(areas.find("Bakı", "Mars")).isEmpty();
        assertThat(areas.areas("Gəncə")).isNotEmpty();
    }

    @Test
    void resolvePrefersAreaOverCityCenter() {
        GeoPlace p = geo.resolve("Bakı", "Əhmədli", null);
        assertThat(p.precision()).isEqualTo(GeoPlace.Precision.AREA);
        assertThat(p.address()).isEqualTo("Bakı, Əhmədli");
        assertThat(p.lat()).isBetween(40.37, 40.40);
    }

    @Test
    void addressThatIsAnAreaNameIsTreatedAsArea() {
        GeoPlace p = geo.resolve("Bakı", null, "Bakıxanov");
        assertThat(p.precision()).isEqualTo(GeoPlace.Precision.AREA);
        assertThat(p.area()).isEqualTo("Bakıxanov");
    }

    @Test
    void streetWithoutOsmFallsBackToAreaAndKeepsTheText() {
        GeoPlace p = geo.resolve("Bakı", "Əhmədli", "Nizami küç. 5");
        assertThat(p.precision()).isEqualTo(GeoPlace.Precision.AREA);
        assertThat(p.address()).isEqualTo("Bakı, Əhmədli, Nizami küç. 5");
    }

    @Test
    void unknownAreaFallsBackToCityCenterAndUnknownCityIsNull() {
        GeoPlace p = geo.resolve("Şəki", "Naməlum məhəllə", null);
        assertThat(p.precision()).isEqualTo(GeoPlace.Precision.CITY);
        assertThat(p.address()).isEqualTo("Şəki, Naməlum məhəllə");
        assertThat(geo.resolve("Atlantida", null, null)).isNull();
    }

    @Test
    void searchReturnsDirectoryMatchesWithoutInternet() {
        assertThat(geo.search("Əhməd", "Bakı", 5)).extracting(GeoPlace::label).contains("Əhmədli");
        assertThat(geo.search("28", null, 5)).extracting(GeoPlace::label).contains("28 May");
    }

    @Test
    void reverseWithoutOsmNamesTheNearestArea() {
        GeoPlace p = geo.reverse(40.3860, 49.9540);
        assertThat(p.area()).isEqualTo("Əhmədli");
    }

    @Test
    void osmResultIsParsedIntoAddress() throws Exception {
        var node = new ObjectMapper().readTree("""
                {"lat":"40.3851","lon":"49.9561","name":"","display_name":"5, Nizami küçəsi, Əhmədli, Bakı",
                 "address":{"house_number":"5","road":"Nizami küçəsi","suburb":"Əhmədli","city":"Bakı"}}""");
        GeoPlace p = OsmGeocoder.toPlace(node);
        assertThat(p.precision()).isEqualTo(GeoPlace.Precision.ADDRESS);
        assertThat(p.label()).isEqualTo("Nizami küçəsi 5");
        assertThat(p.address()).isEqualTo("Bakı, Əhmədli, Nizami küçəsi 5");
    }

    @Test
    void googleMapsLinkGivesExactPointWithAddress() {
        GeoPlace p = geo.resolve("Bakı", null, "https://www.google.com/maps/@40.3860,49.9540,17z");
        assertThat(p.precision()).isEqualTo(GeoPlace.Precision.ADDRESS);
        assertThat(p.source()).isEqualTo("LINK");
        assertThat(p.lat()).isEqualTo(40.3860);
        assertThat(p.area()).isEqualTo("Əhmədli");
        assertThat(p.address()).startsWith("Bakı");

        // Şəhər yanlış/naməlum olsa da link işləyir
        GeoPlace far = geo.resolve("Atlantida", null, "40.6828, 46.3606");
        assertThat(far).isNotNull();
        assertThat(far.precision()).isEqualTo(GeoPlace.Precision.ADDRESS);

        assertThat(geo.search("https://maps.google.com/?q=40.3860,49.9540", null, 5)).singleElement()
                .satisfies(x -> assertThat(x.label()).startsWith("Xəritə linki"));
        assertThat(geo.search("https://maps.app.goo.gl/offline", null, 5)).isEmpty();   // testdə şəbəkə yoxdur
    }

    @Test
    void linkWithOnlyPlaceNameFallsBackToSettlement() {
        // iPhone paylaşımı: maps.google.com?q=Ad,+Qəsəbə+1000&ftid=... (koordinatsız); internetsiz test — ad hissələrlə axtarılır
        GeoPlace p = geo.resolve("Bakı", null, "https://maps.google.com?q=Sea+Breeze+Resort,+Nardaran+1000&ftid=0x1:0x2");
        assertThat(p.area()).isEqualTo("Nardaran");
        assertThat(p.precision()).isEqualTo(GeoPlace.Precision.AREA);
        assertThat(p.source()).isEqualTo("LINK");
    }
}
