package az.freight.service;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.entity.Truck;
import az.freight.enums.CargoType;
import az.freight.enums.TruckType;
import az.freight.service.assistant.AssistantPrompt;
import az.freight.service.assistant.AssistantTools;
import az.freight.service.assistant.CityDirectory;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** AI testlərində tapılan səhvlərin qarşısını alan köməkçi funksiyalar. */
class AssistantHelpersTest {

    @Test
    void addressKeepsCity() {
        assertThat(CityDirectory.withCity("Gəncə", "Nizami küç. 5")).isEqualTo("Gəncə, Nizami küç. 5");
        assertThat(CityDirectory.withCity("Bakı", "Qaradağ sement zavodu")).isEqualTo("Bakı, Qaradağ sement zavodu");
        assertThat(CityDirectory.withCity("Gəncə", "Gəncə un dəyirmanı")).isEqualTo("Gəncə un dəyirmanı");
        assertThat(CityDirectory.withCity("Sumqayıt", "Sumqayıt Kimya Sənaye Parkı")).isEqualTo("Sumqayıt Kimya Sənaye Parkı");
        assertThat(CityDirectory.withCity("Bakı", null)).isEqualTo("Bakı");
        assertThat(CityDirectory.withCity("Bakı", "  ")).isEqualTo("Bakı");
    }

    @Test
    void calendarNamesDayAfterTomorrow() {
        String cal = AssistantPrompt.calendar(LocalDate.of(2026, 12, 10));
        assertThat(cal).startsWith("bu gün = 2026-12-10 (cümə axşamı); sabah = 2026-12-11 (cümə); birigün = 2026-12-12 (şənbə)");
        assertThat(cal).contains("2026-12-14 (bazar ertəsi)");
    }

    @Test
    void unrealisticTrucksAreSkipped() {
        Truck ok = new Truck();
        ok.setCapacityTons(20);
        ok.setBodyLengthM(13.6);
        assertThat(FleetPlanner.unrealistic(ok)).isNull();

        Truck huge = new Truck();
        huge.setCapacityTons(100_000_000);
        assertThat(FleetPlanner.unrealistic(huge)).contains("tonnaj");

        Truck longBody = new Truck();
        longBody.setCapacityTons(20);
        longBody.setBodyLengthM(45.0);
        assertThat(FleetPlanner.unrealistic(longBody)).contains("uzunluğu");
    }

    @Test
    void pieceLongerThanLegalBodyNeverFitsUnknownTruck() {
        Truck unknown = new Truck();          // kuzov ölçüsü bazada yoxdur
        unknown.setType(TruckType.TENT);
        unknown.setCapacityTons(30);
        var pipe18 = new FleetPlanner.Request(CargoType.HEAVY_MACHINERY, 12, null, 18.0, 0.5, 0.5, null, true, false, null, null);
        var pipe12 = new FleetPlanner.Request(CargoType.HEAVY_MACHINERY, 12, null, 12.0, 0.5, 0.5, null, true, false, null, null);
        assertThat(FleetPlanner.fits(unknown, pipe18)).isFalse();
        assertThat(FleetPlanner.fits(unknown, pipe12)).isTrue();
    }

    @Test
    void dateOnlyMeansWholeDay() {
        var midnight = LocalDate.of(2026, 12, 12).atStartOfDay(java.time.ZoneId.of("Asia/Baku")).toInstant();
        assertThat(AssistantTools.isMidnight(midnight)).isTrue();
        assertThat(AssistantTools.isMidnight(midnight.plusSeconds(8 * 3600))).isFalse();
    }
}
