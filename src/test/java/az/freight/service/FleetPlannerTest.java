package az.freight.service;

import az.freight.entity.Truck;
import az.freight.enums.CargoType;
import az.freight.enums.TruckStatus;
import az.freight.enums.TruckType;
import az.freight.repository.TruckRepository;
import az.freight.service.FleetPlanner.Plan;
import az.freight.service.FleetPlanner.Request;
import az.freight.service.FleetPlanner.Verdict;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FleetPlannerTest {

    private FleetPlanner planner;

    private static Truck truck(TruckType type, double tons, Double l, Double w, Double h, Double vol) {
        Truck t = new Truck();
        t.setType(type);
        t.setCapacityTons(tons);
        t.setBodyLengthM(l);
        t.setBodyWidthM(w);
        t.setBodyHeightM(h);
        t.setVolumeM3(vol);
        t.setStatus(TruckStatus.FREE);
        return t;
    }

    private static Request req(CargoType type, double tons) {
        return new Request(type, tons, null, null, null, null, null, true, false, null, null);
    }

    @BeforeEach
    void fleet() {
        Truck reefer = truck(TruckType.REFRIGERATED, 16, 13.0, 2.45, 2.5, 80.0);
        reefer.setTempMin(-25.0);
        reefer.setTempMax(10.0);
        Truck tanker = truck(TruckType.TANKER, 25, null, null, null, 30.0);
        tanker.setAdrCertified(true);
        Truck box = truck(TruckType.BOX, 5, 4.2, 2.1, 2.0, 18.0);
        box.setStatus(TruckStatus.MAINTENANCE);
        TruckRepository repo = mock(TruckRepository.class);
        when(repo.findAll()).thenReturn(List.of(
                truck(TruckType.TENT, 20, 13.6, 2.45, 2.7, 90.0),
                truck(TruckType.TENT, 20, 13.6, 2.45, 2.7, 90.0),
                truck(TruckType.TENT, 10, 7.0, 2.4, 2.4, 40.0),
                reefer, tanker, box,
                truck(TruckType.FLATBED, 25, 13.6, 2.5, null, null)));
        planner = new FleetPlanner(repo);
    }

    @Test
    void fitsOneTruck() {
        assertThat(planner.plan(req(CargoType.DRY_GOODS, 15)).verdict()).isEqualTo(Verdict.SINGLE_TRUCK);
    }

    @Test
    void heavyCargoIsSplitAndPartsSumToTotal() {
        Plan p = planner.plan(req(CargoType.DRY_GOODS, 45));
        assertThat(p.verdict()).isEqualTo(Verdict.SPLIT);
        assertThat(p.parts()).hasSize(3);
        assertThat(p.parts()).allSatisfy(x -> assertThat(x.tons()).isLessThanOrEqualTo(20));
        assertThat(p.parts().stream().mapToDouble(FleetPlanner.Part::tons).sum()).isEqualTo(45.0);
    }

    @Test
    void moreThanWholeFleetNeedsSeveralTrips() {
        Plan p = planner.plan(req(CargoType.DRY_GOODS, 120));
        assertThat(p.verdict()).isEqualTo(Verdict.MULTI_TRIP);
        assertThat(p.trips()).isEqualTo(3);
        assertThat(p.parts().stream().mapToDouble(FleetPlanner.Part::tons).sum()).isEqualTo(120.0);
    }

    @Test
    void bulkyLightCargoIsSplitByVolume() {
        Plan p = planner.plan(new Request(CargoType.DRY_GOODS, 10, 200.0, null, null, null, null, true, false, null, null));
        assertThat(p.verdict()).isEqualTo(Verdict.SPLIT);
        assertThat(p.parts()).allSatisfy(x -> assertThat(x.volumeM3()).isLessThanOrEqualTo(90));
    }

    @Test
    void overlongPieceIsImpossibleWithReason() {
        Plan p = planner.plan(new Request(CargoType.HEAVY_MACHINERY, 16, null, 18.0, 0.5, 0.5, null, true, false, null, null));
        assertThat(p.verdict()).isEqualTo(Verdict.IMPOSSIBLE);
        assertThat(p.problems()).anyMatch(x -> x.contains("13.6"));
        assertThat(p.options()).anyMatch(x -> x.contains("trall"));
    }

    @Test
    void indivisibleTooHeavyAndTooTallReportsBothReasons() {
        Plan p = planner.plan(new Request(CargoType.HEAVY_MACHINERY, 40, null, 6.0, 2.4, 3.0, null, false, false, null, null));
        assertThat(p.verdict()).isEqualTo(Verdict.IMPOSSIBLE);
        assertThat(p.problems()).hasSize(2);
    }

    @Test
    void temperatureOutOfRange() {
        Plan p = planner.plan(new Request(CargoType.FROZEN_FOOD, 8, null, null, null, null, null, true, false, -30.0, -18.0));
        assertThat(p.verdict()).isEqualTo(Verdict.IMPOSSIBLE);
        assertThat(p.problems().get(0)).contains("-25");
    }

    @Test
    void absurdInputIsInvalidOrWarned() {
        assertThat(planner.plan(req(CargoType.DRY_GOODS, 0)).verdict()).isEqualTo(Verdict.INVALID);
        assertThat(planner.plan(new Request(CargoType.FROZEN_FOOD, 5, null, null, null, null, null, true, false, 5.0, -5.0))
                .verdict()).isEqualTo(Verdict.INVALID);
        assertThat(planner.plan(new Request(CargoType.DRY_GOODS, 10, 0.5, null, null, null, null, true, false, null, null))
                .warnings()).anyMatch(x -> x.contains("Sıxlıq"));
    }

    @Test
    void noTruckOfRequiredType() {
        Plan p = planner.plan(req(CargoType.BULK_MATERIAL, 10));   // DUMP yoxdur
        assertThat(p.verdict()).isEqualTo(Verdict.IMPOSSIBLE);
    }

    @Test
    void hazardousNeedsAdr() {
        assertThat(planner.plan(new Request(CargoType.LIQUID, 20, null, null, null, null, null, true, true, null, null))
                .verdict()).isEqualTo(Verdict.SINGLE_TRUCK);
        assertThat(planner.plan(new Request(CargoType.DRY_GOODS, 5, null, null, null, null, null, true, true, null, null))
                .verdict()).isEqualTo(Verdict.IMPOSSIBLE);
    }

    @Test
    void textNeverContainsPlates() {
        assertThat(planner.plan(req(CargoType.DRY_GOODS, 45)).toText()).contains("DAXİLİ").doesNotContain("plate");
    }

    @Test
    void splitRespectsWholePieces() {
        // 60 t, hər parça 22 t: yalnız platforma (25 t) götürür, hər reysdə 1 parça
        Plan p = planner.plan(new Request(CargoType.HEAVY_MACHINERY, 60, null, null, null, null, 22.0, true, false, null, null));
        assertThat(p.verdict()).isEqualTo(Verdict.MULTI_TRIP);
        assertThat(p.parts()).extracting(FleetPlanner.Part::tons).containsExactly(22.0, 22.0, 16.0);
    }

    @Test
    void catalogShowsCapabilitiesButNotFleetSize() {
        String c = planner.catalog("UN nömrəsi ilə");
        assertThat(c).contains("Quru yük").contains("Soyuq zəncir").contains("-25").contains("ADR");
        assertThat(c).contains("Tökmə yük");                 // özüboşaldan yoxdur → "partnyor vasitəsilə"
        assertThat(c).doesNotContain(" maşın (boş");          // say yoxdur
        assertThat(c).doesNotContain("furqon");               // təmirdəki furqon kataloqa düşmür
    }
}
