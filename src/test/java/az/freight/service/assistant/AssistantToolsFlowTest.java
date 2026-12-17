package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import az.freight.autopilot.AutopilotStore;
import az.freight.dto.OrderDto;
import az.freight.entity.Customer;
import az.freight.enums.CargoType;
import az.freight.enums.CustomerStatus;
import az.freight.enums.OrderStatus;
import az.freight.exception.ApiException;
import az.freight.service.CustomerService;
import az.freight.service.FleetPlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

/**
 * Köməkçi alətlərinin layihə → təsdiq axını: bölünmüş və xüsusi daşıma, ADR, ləğv, söhbətdən təsdiq,
 * hissələrdən biri alınmayanda geri qaytarma. Baza servisi və flot planlayıcısı Mockito ilə.
 */
class AssistantToolsFlowTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T08:00:00Z"));
    private final Customer customer = new Customer();
    private final AtomicLong ids = new AtomicLong(1000);
    private CustomerService customers;
    private AutopilotStore autopilot;
    private FleetPlanner.Plan plan;
    private AssistantTools tools;

    @BeforeEach
    void setUp() {
        customers = mock(CustomerService.class);
        autopilot = mock(AutopilotStore.class);
        FleetPlanner planner = mock(FleetPlanner.class);
        plan = plan(FleetPlanner.Verdict.SINGLE_TRUCK, List.of());
        when(planner.plan(any())).thenAnswer(inv -> plan);
        when(planner.catalog(any())).thenReturn("KATALOQ");
        when(customers.myOrders(any(), anyInt(), anyInt())).thenReturn(new PageImpl<>(List.of()));
        when(customers.createOrder(any(), any())).thenAnswer(inv -> created(inv.getArgument(1)));
        tools = new AssistantTools(customers, planner, autopilot, json, new InMemoryPendingActions(clock), "ADR qaydası");
        customer.setId(7L);
        customer.setName("Test MMC");
        customer.setStatus(CustomerStatus.ACTIVE);
    }

    private OrderDto created(OrderDto d) {
        long id = ids.incrementAndGet();
        d.setId(id);
        d.setOrderNo("166-2026-0" + id);
        d.setStatus(OrderStatus.CREATED);
        return d;
    }

    private static FleetPlanner.Plan plan(FleetPlanner.Verdict v, List<String> problems) {
        return new FleetPlanner.Plan(v, List.of(), 1, 20, problems, List.of(), List.of("Partnyor daşıması"), Map.of());
    }

    private ObjectNode order(double tons) {
        return json.createObjectNode()
                .put("pickup_city", "Bakı").put("pickup_address", "Binəqədi bazarı").put("dest_city", "Gəncə")
                .put("cargo_type", "DRY_GOODS").put("tons", tons).put("description", "un")
                .put("pickup_from", "2026-12-12");
    }

    private TurnContext ctx(String requestId, String lastMessage) {
        return new TurnContext(customer, lastMessage, requestId);
    }

    private PendingAction draft(ObjectNode in) {
        ToolResult r = tools.run(ctx("draft-" + ids.incrementAndGet(), "sifariş"), "create_order", in);
        assertThat(r.error()).as(r.text()).isFalse();
        return tools.current(customer);
    }

    // ------------------------------------------------------------ bölünmüş yük

    @Test
    void heavyLoadIsSplitIntoSeparateOrders() {
        plan = plan(FleetPlanner.Verdict.SPLIT, List.of());
        ArrayNode parts = json.createArrayNode();
        parts.addObject().put("tons", 20);
        parts.addObject().put("tons", 15).put("volume_m3", 40);
        PendingAction a = draft(order(35).set("parts", parts));
        assertThat(a.orders()).hasSize(2);
        assertThat(a.summary()).contains("2 ayrı sifarişə bölünəcək", "20 t", "15 t");
        assertThat(a.orders().get(1).order().getReferenceNo()).startsWith("Hissə 2/2");

        ToolResult done = tools.confirm(customer, a.id());
        assertThat(done.text()).contains("2 sifarişə bölündü");
        verify(autopilot, never()).manualOnly(anyLong(), eq(true));
    }

    @Test
    void wrongSplitsAreRejected() {
        plan = plan(FleetPlanner.Verdict.SPLIT, List.of());
        assertThatThrownBy(() -> tools.buildDraft(order(35))).isInstanceOf(ApiException.class)
                .hasMessageContaining("bir maşına sığmır");

        ArrayNode sumWrong = json.createArrayNode();
        sumWrong.addObject().put("tons", 20);
        sumWrong.addObject().put("tons", 5);
        assertThatThrownBy(() -> tools.buildDraft(order(35).set("parts", sumWrong))).hasMessageContaining("cəmi");

        ArrayNode tooBig = json.createArrayNode();
        tooBig.addObject().put("tons", 25);
        tooBig.addObject().put("tons", 10);
        assertThatThrownBy(() -> tools.buildDraft(order(35).set("parts", tooBig))).hasMessageContaining("sığmır");

        ArrayNode zero = json.createArrayNode();
        zero.addObject().put("tons", 20);
        zero.addObject().put("tons", 0);
        zero.addObject().put("tons", 15);
        assertThatThrownBy(() -> tools.buildDraft(order(35).set("parts", zero))).hasMessageContaining("müsbət");
    }

    @Test
    void failedPartRollsBackCreatedOnesAndKeepsDraft() {
        plan = plan(FleetPlanner.Verdict.SPLIT, List.of());
        ArrayNode parts = json.createArrayNode();
        parts.addObject().put("tons", 20);
        parts.addObject().put("tons", 15);
        PendingAction a = draft(order(35).set("parts", parts));

        doAnswer(inv -> created(inv.getArgument(1)))
                .doThrow(new IllegalStateException("baza xətası"))
                .when(customers).createOrder(any(), any());
        assertThatThrownBy(() -> tools.confirm(customer, a.id())).isInstanceOf(IllegalStateException.class);
        verify(customers).cancelOrder(eq(customer), anyLong(), any());
        assertThat(tools.current(customer)).isNotNull();   // layihə itmir, yenidən təsdiq etmək olar
    }

    // ------------------------------------------------------------ flot

    @Test
    void impossibleLoadNeedsSpecialTransportAndGoesToDispatcher() {
        plan = plan(FleetPlanner.Verdict.IMPOSSIBLE, List.of("Uzunluq 18 m"));
        assertThatThrownBy(() -> tools.buildDraft(order(10))).hasMessageContaining("special_transport");

        PendingAction a = draft(order(10).put("special_transport", true));
        assertThat(a.summary()).contains("xüsusi daşıma");
        ToolResult done = tools.confirm(customer, a.id());
        assertThat(done.text()).contains("dispetçer əl ilə baxacaq");
        verify(autopilot).manualOnly(anyLong(), eq(true));
    }

    @Test
    void invalidDataIsRejected() {
        plan = plan(FleetPlanner.Verdict.INVALID, List.of("Çəki 0"));
        assertThatThrownBy(() -> tools.buildDraft(order(10))).hasMessageContaining("Məlumat səhvdir");
    }

    // ------------------------------------------------------------ yük detalları

    @Test
    void hazardousCargoNeedsUnNumber() {
        assertThatThrownBy(() -> tools.buildDraft(order(5).put("hazardous", true))).hasMessageContaining("UN");
        PendingAction a = draft(order(5).put("hazardous", true).put("un_number", "1203"));
        assertThat(a.summary()).contains("UN1203");
    }

    @Test
    void detailedSummaryListsEverything() {
        ObjectNode in = order(8)
                .put("cargo_type", "FROZEN_FOOD").put("temp_min", -20).put("temp_max", -15)
                .put("volume_m3", 30).put("packages_count", 12).put("package_type", "PALLET")
                .put("urgent", true).put("fragile", true)
                .put("pickup_from", "2026-12-12T09:00").put("pickup_to", "2026-12-12T12:00")
                .put("delivery_to", "2026-12-14")
                .put("piece_length_m", 1.2).put("piece_width_m", 0.8).put("heaviest_piece_t", 0.5).put("divisible", false);
        PendingAction a = draft(in);
        assertThat(a.summary()).contains("soyuq zəncir", "Temperatur", "Həcm", "Qablaşdırma: 12 PALLET", "Təcili", "09:00");
        assertThat(a.orders().get(0).order().getSpecialInstructions()).contains("Ən böyük parça", "bölünməz");

        assertThatThrownBy(() -> tools.buildDraft(order(5).put("package_type", "BARREL"))).hasMessageContaining("package_type");
        assertThatThrownBy(() -> tools.buildDraft(order(5).put("cargo_type", "GAS"))).hasMessageContaining("cargo_type");
        assertThatThrownBy(() -> tools.buildDraft(order(5).put("pickup_from", "sabah"))).hasMessageContaining("Tarix");
    }

    @Test
    void everyCargoTypeHasAName() {
        for (CargoType t : CargoType.values()) {
            String s = AssistantTools.summary(tools.buildDraft(order(5).put("cargo_type", t.name())));
            assertThat(s).doesNotContain("Yük: ?");
        }
    }

    @Test
    void routeErrorsStopTheDraft() {
        ObjectNode samePlace = order(5).put("dest_city", "Bakı").put("dest_address", "Binəqədi bazarı");
        assertThatThrownBy(() -> tools.buildDraft(samePlace)).hasMessageContaining("eyni yer");
        assertThatThrownBy(() -> tools.buildDraft(order(5).put("pickup_from", "2026-11-01"))).hasMessageContaining("keçmişdə");
    }

    // ------------------------------------------------------------ ləğv və təsdiq

    @Test
    void cancelOnlyWaitingOrders() {
        OrderDto waiting = new OrderDto();
        waiting.setId(55L);
        waiting.setOrderNo("166-2026-00055");
        waiting.setStatus(OrderStatus.CREATED);
        waiting.setTons(5);
        when(customers.myOrder(customer, 55L)).thenReturn(waiting);
        when(customers.cancelOrder(eq(customer), eq(55L), any())).thenReturn(waiting);

        ToolResult r = tools.run(ctx("c1", "ləğv et"), "cancel_order", json.createObjectNode().put("order_id", 55).put("reason", "lazım deyil"));
        assertThat(r.text()).contains("LƏĞV HƏLƏ EDİLMƏYİB");
        ToolResult done = tools.confirm(customer, tools.current(customer).id());
        assertThat(done.text()).contains("ləğv edildi");
        verify(customers).cancelOrder(customer, 55L, "lazım deyil");

        OrderDto assigned = new OrderDto();
        assigned.setId(56L);
        assigned.setOrderNo("166-2026-00056");
        assigned.setStatus(OrderStatus.TRUCK_ASSIGNED);
        when(customers.myOrder(customer, 56L)).thenReturn(assigned);
        assertThat(tools.run(ctx("c2", "ləğv et"), "cancel_order", json.createObjectNode().put("order_id", 56)).error()).isTrue();
    }

    @Test
    void confirmFromChatNeedsAPlainYesInTheNextMessage() {
        assertThat(tools.run(ctx("q0", "bəli"), "confirm_action", json.createObjectNode()).text()).contains("LAYİHƏ YOXDUR");

        tools.run(ctx("q1", "Bakıdan Gəncəyə 5 ton"), "create_order", order(5));
        // eyni cavabda təsdiq olmaz
        assertThat(tools.run(ctx("q1", "bəli"), "confirm_action", json.createObjectNode()).error()).isTrue();
        // sadə razılıq deyil
        assertThat(tools.run(ctx("q2", "yox, 6 ton olsun"), "confirm_action", json.createObjectNode()).error()).isTrue();

        ToolResult ok = tools.run(ctx("q3", "bəli"), "confirm_action", json.createObjectNode());
        assertThat(ok.error()).isFalse();
        assertThat(ok.text()).contains("Sifariş yaradıldı");
        // təkrar "bəli": yeni sifariş yaradılmır
        assertThat(tools.run(ctx("q4", "bəli"), "confirm_action", json.createObjectNode()).text()).contains("ARTIQ İCRA OLUNUB");

        assertThatThrownBy(() -> tools.confirm(customer, "yoxdur")).isInstanceOf(ApiException.class);
    }

    @Test
    void listsOrdersAndCatalog() {
        assertThat(tools.run(ctx("l0", "sifarişlərim"), "list_my_orders", json.createObjectNode()).text()).isEqualTo("Sifariş yoxdur.");
        OrderDto o = created(new OrderDto());
        o.setCargoType(CargoType.DRY_GOODS);
        o.setTons(5);
        o.setDestAddress("Gəncə");
        when(customers.myOrders(any(), anyInt(), anyInt())).thenReturn(new PageImpl<>(List.of(o)));
        assertThat(tools.run(ctx("l1", "sifarişlərim"), "list_my_orders", json.createObjectNode()).text())
                .contains("nömrə=" + o.getOrderNo(), "status=CREATED");
        assertThat(tools.run(ctx("l2", "nə daşıyırsınız"), "service_catalog", json.createObjectNode()).text()).isEqualTo("KATALOQ");
    }
}
