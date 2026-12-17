package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import az.freight.autopilot.AutopilotStore;
import az.freight.dto.OrderDto;
import az.freight.entity.Customer;
import az.freight.enums.CustomerStatus;
import az.freight.enums.OrderStatus;
import az.freight.exception.ApiException;
import az.freight.geo.AreaDirectory;
import az.freight.geo.GeoService;
import az.freight.geo.OsmGeocoder;
import az.freight.service.CustomerService;
import az.freight.service.FleetPlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

/**
 * Köməkçinin şəhərdaxili ünvanları: məhəllə və küçə koordinata çevrilir, dəqiqlik qeydi əlavə olunur.
 * OSM söndürülüb (internet yoxdur), yalnız məhəllə siyahısı işləyir.
 */
class AssistantToolsGeoTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T08:00:00Z"));
    private final Customer customer = new Customer();
    private CustomerService customers;
    private AssistantTools tools;

    @BeforeEach
    void setUp() throws Exception {
        customers = mock(CustomerService.class);
        FleetPlanner planner = mock(FleetPlanner.class);
        when(planner.plan(any())).thenReturn(new FleetPlanner.Plan(FleetPlanner.Verdict.SINGLE_TRUCK, List.of(), 1, 20,
                List.of(), List.of(), List.of(), Map.of()));
        when(customers.myOrders(any(), anyInt(), anyInt())).thenReturn(new PageImpl<>(List.of()));
        when(customers.createOrder(any(), any())).thenAnswer(inv -> {
            OrderDto d = inv.getArgument(1);
            d.setId(900L);
            d.setOrderNo("166-2026-00900");
            d.setStatus(OrderStatus.CREATED);
            return d;
        });
        GeoService geo = new GeoService(new AreaDirectory(new ObjectMapper()), new OsmGeocoder(false, "http://localhost:1", ""));
        tools = new AssistantTools(customers, planner, mock(AutopilotStore.class), json,
                new InMemoryPendingActions(clock), "ADR", geo);
        customer.setId(7L);
        customer.setName("Test MMC");
        customer.setStatus(CustomerStatus.ACTIVE);
    }

    private ObjectNode order(String pickupCity, String pickupArea, String destCity, String destArea) {
        ObjectNode in = json.createObjectNode()
                .put("pickup_city", pickupCity).put("dest_city", destCity)
                .put("cargo_type", "DRY_GOODS").put("tons", 3).put("description", "mebel")
                .put("pickup_from", "2026-12-12");
        if (pickupArea != null) in.put("pickup_area", pickupArea);
        if (destArea != null) in.put("dest_area", destArea);
        return in;
    }

    private TurnContext ctx(String requestId) {
        return new TurnContext(customer, "Əhmədlidən Bakıxanova 3 ton", requestId);
    }

    @Test
    void sameCityOrderUsesAreaPointsAndWarnsAboutPrecision() {
        AssistantTools.Draft d = tools.buildDraft(order("Bakı", "Əhmədli", "Bakı", "Bakıxanov"));
        OrderDto o = d.orders().get(0).order();
        assertThat(o.getPickupAddress()).isEqualTo("Bakı, Əhmədli");
        assertThat(o.getDestAddress()).isEqualTo("Bakı, Bakıxanov");
        assertThat(o.getPickupLat()).isNotEqualTo(o.getLat());
        assertThat(o.getSpecialInstructions()).contains("Yükləmə nöqtəsi", "Çatdırılma nöqtəsi");
        assertThat(d.customerNotes()).anyMatch(n -> n.contains("dəqiq ünvanı"));
    }

    @Test
    void intercityWithoutAreasKeepsOldBehaviour() {
        AssistantTools.Draft d = tools.buildDraft(order("Bakı", null, "Gəncə", null));
        OrderDto o = d.orders().get(0).order();
        assertThat(o.getPickupAddress()).isEqualTo("Bakı");
        assertThat(o.getSpecialInstructions() == null ? "" : o.getSpecialInstructions()).doesNotContain("nöqtəsi");
        assertThat(d.customerNotes()).noneMatch(n -> n.contains("dəqiq ünvanı"));
    }

    @Test
    void streetWithoutGeocoderFallsBackToAreaAndKeepsText() {
        ObjectNode in = order("Bakı", "Əhmədli", "Sumqayıt", null).put("pickup_address", "Nizami küç. 5");
        AssistantTools.Draft d = tools.buildDraft(in);
        assertThat(d.orders().get(0).order().getPickupAddress()).isEqualTo("Bakı, Əhmədli, Nizami küç. 5");
        assertThat(d.customerNotes()).anyMatch(n -> n.contains("dəqiq ünvanı"));   // küçə tapılmadı
    }

    @Test
    void unknownCityIsRejected() {
        assertThatThrownBy(() -> tools.buildDraft(order("Atlantida", null, "Bakı", null)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void createConfirmAndDismissThroughTools() {
        ToolResult draft = tools.run(ctx("r1"), "create_order", order("Bakı", "Əhmədli", "Bakı", "28 May"));
        assertThat(draft.error()).isFalse();
        assertThat(draft.text()).contains("LAYİHƏ HAZIRDIR", "Əhmədli");
        PendingAction pending = tools.current(customer);
        assertThat(pending).isNotNull();

        ToolResult done = tools.confirm(customer, pending.id());
        assertThat(done.error()).isFalse();
        assertThat(done.text()).contains("166-2026-00900");
        assertThat(tools.current(customer)).isNull();
        // təkrar klik: eyni nəticə, ikinci sifariş yoxdur
        assertThat(tools.confirm(customer, pending.id()).text()).isEqualTo(done.text());

        tools.run(ctx("r2"), "create_order", order("Bakı", "Yasamal", "Bakı", "Bakıxanov"));
        PendingAction second = tools.current(customer);
        tools.dismiss(customer, second.id());
        assertThat(tools.current(customer)).isNull();
    }

    @Test
    void fleetCheckAndBadInput() {
        ToolResult fleet = tools.run(ctx("r3"), "check_fleet", order("Bakı", "Əhmədli", "Bakı", "Bakıxanov"));
        assertThat(fleet.error()).isFalse();
        assertThat(tools.run(ctx("r4"), "nope", json.createObjectNode()).error()).isTrue();
        assertThat(tools.run(ctx("r5"), "create_order", null).error()).isTrue();

        customer.setStatus(CustomerStatus.PENDING);
        assertThat(tools.run(ctx("r6"), "create_order", order("Bakı", null, "Gəncə", null)).error()).isTrue();
    }

    @Test
    void googleMapsLinkFromCustomerIsExactPoint() {
        ObjectNode in = order("Bakı", null, "Bakı", "Bakıxanov").put("pickup_address", "https://www.google.com/maps/@40.3860,49.9540,17z");
        AssistantTools.Draft d = tools.buildDraft(in);
        OrderDto o = d.orders().get(0).order();
        assertThat(o.getPickupLat()).isEqualTo(40.3860);
        assertThat(o.getPickupLon()).isEqualTo(49.9540);
        assertThat(o.getPickupAddress()).contains("Əhmədli");
        assertThat(o.getSpecialInstructions() == null ? "" : o.getSpecialInstructions()).doesNotContain("Yükləmə nöqtəsi");
    }

    @Test
    void findPlaceTellsCityOfLinkOrAddress() {
        String link = tools.run(ctx("f1"), "find_place", json.createObjectNode().put("query", "https://www.google.com/maps/@40.3860,49.9540,17z")).text();
        assertThat(link).contains("TAPILDI", "şəhər: Bakı", "məhəllə: Əhmədli", "40.38600, 49.95400");

        assertThat(tools.run(ctx("f2"), "find_place", json.createObjectNode().put("query", "https://maps.app.goo.gl/offline")).text())
                .contains("TAPILMADI", "sancaq");
        assertThat(tools.run(ctx("f3"), "find_place", json.createObjectNode().put("query", "Əhmədli").put("city", "Bakı")).text())
                .contains("TAPILDI", "Əhmədli");
        assertThat(tools.run(ctx("f4"), "find_place", json.createObjectNode()).error()).isTrue();
    }
}
