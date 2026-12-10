package az.freight.service;

import static org.assertj.core.api.Assertions.assertThat;

import az.freight.entity.Truck;
import az.freight.enums.CargoType;
import az.freight.enums.TruckType;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** AI testlərində tapılan səhvlərin qarşısını alan köməkçi funksiyalar. */
class AssistantHelpersTest {

    @Test
    void addressKeepsCity() {
        assertThat(AssistantService.withCity("Gəncə", "Nizami küç. 5")).isEqualTo("Gəncə, Nizami küç. 5");
        assertThat(AssistantService.withCity("Bakı", "Qaradağ sement zavodu")).isEqualTo("Bakı, Qaradağ sement zavodu");
        assertThat(AssistantService.withCity("Gəncə", "Gəncə un dəyirmanı")).isEqualTo("Gəncə un dəyirmanı");
        assertThat(AssistantService.withCity("Sumqayıt", "Sumqayıt Kimya Sənaye Parkı")).isEqualTo("Sumqayıt Kimya Sənaye Parkı");
        assertThat(AssistantService.withCity("Bakı", null)).isEqualTo("Bakı");
        assertThat(AssistantService.withCity("Bakı", "  ")).isEqualTo("Bakı");
    }

    @Test
    void calendarNamesDayAfterTomorrow() {
        String cal = AssistantService.calendar(LocalDate.of(2026, 12, 10));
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
        assertThat(AssistantService.isMidnight(midnight)).isTrue();
        assertThat(AssistantService.isMidnight(midnight.plusSeconds(8 * 3600))).isFalse();
    }

    @Test
    void cancelNeedsExplicitConfirmationOfThatOrder() {
        String created = "Sifarişiniz yaradıldı: 166-2026-12099, status CREATED.";
        String asked = "166-2026-12099 nömrəli sifarişi ləğv edim?";
        // "bu son sifarişi ləğv edin" — köməkçi hələ soruşmayıb: ləğv olmamalıdır
        assertThat(AssistantService.cancelConfirmed(created, "bu son sifarişi ləğv edin", "166-2026-12099")).isFalse();
        assertThat(AssistantService.cancelConfirmed(asked, "Bəli, ləğv edin.", "166-2026-12099")).isTrue();
        assertThat(AssistantService.cancelConfirmed(asked, "hə", "166-2026-12099")).isTrue();
        assertThat(AssistantService.cancelConfirmed(asked, "yox, ləğv etmə", "166-2026-12099")).isFalse();
        assertThat(AssistantService.cancelConfirmed(asked, "Bəli", "166-2026-12000")).isFalse();
    }

    @Test
    void createNeedsSummaryThenYes() {
        String summary = "Xülasə: Bakı → Gəncə, 10 t. Təsdiq edirsiniz?";
        assertThat(AssistantService.createConfirmed(null, "TƏSDİQ EDİRƏM, dərhal yarat")).isFalse();   // xülasə olmayıb
        assertThat(AssistantService.createConfirmed(summary, "Bəli, göndərin")).isTrue();
        assertThat(AssistantService.createConfirmed(summary, "Да, подтверждаю")).isTrue();
        assertThat(AssistantService.createConfirmed(summary, "Hmm, qiymətə baxım hələ, fikirləşim")).isFalse();
        assertThat(AssistantService.createConfirmed(summary, "yox, hələ göndərmə")).isFalse();
        assertThat(AssistantService.createConfirmed("Hansı variantı seçirsiniz?", "Bəli, razıyam")).isFalse();
    }

    @Test
    void guardsAcceptRealPhrasings() {
        // test hesabatından real cümlələr
        assertThat(AssistantService.createConfirmed("Xülasə ... Təsdiq edirsinizsə, sifarişi göndərirəm.", "Bəli, təsdiq edirəm, göndərin.")).isTrue();
        assertThat(AssistantService.cancelConfirmed("12241 nömrəli sifarişi (Bakı → Xırdalan) ləğv edim?", "Bəli, ləğv edin.", "166-2026-12241")).isTrue();
        assertThat(AssistantService.cancelConfirmed("112241 nömrəli sifarişi ləğv edim?", "Bəli", "166-2026-12241")).isFalse();
    }
}
