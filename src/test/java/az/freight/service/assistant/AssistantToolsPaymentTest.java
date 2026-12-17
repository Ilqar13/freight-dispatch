package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import az.freight.autopilot.AutopilotStore;
import az.freight.dto.OrderDto;
import az.freight.entity.Customer;
import az.freight.enums.CustomerStatus;
import az.freight.enums.OrderStatus;
import az.freight.enums.PaymentMethod;
import az.freight.enums.Payer;
import az.freight.payment.PaymentService;
import az.freight.pricing.CustomerLedger;
import az.freight.pricing.DiscountOffer;
import az.freight.pricing.PriceQuote;
import az.freight.pricing.QuoteService;
import az.freight.service.CustomerService;
import az.freight.service.FleetPlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;

/** Köməkçi: qiymət, endirim danışığı, ödəniş üsulu, borc və ödəniş linki. */
class AssistantToolsPaymentTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T08:00:00Z"));
    private final Customer customer = new Customer();
    private CustomerService customers;
    private QuoteService quotes;
    private PaymentService payments;
    private AssistantTools tools;

    @BeforeEach
    void setUp() {
        customers = mock(CustomerService.class);
        quotes = mock(QuoteService.class);
        payments = mock(PaymentService.class);
        FleetPlanner planner = mock(FleetPlanner.class);
        when(planner.plan(any())).thenReturn(new FleetPlanner.Plan(FleetPlanner.Verdict.SINGLE_TRUCK, List.of(), 1, 20,
                List.of(), List.of(), List.of(), Map.of()));
        when(customers.myOrders(any(), anyInt(), anyInt())).thenReturn(new PageImpl<>(List.of()));
        when(customers.createOrder(any(), any(), any())).thenAnswer(inv -> {
            OrderDto d = inv.getArgument(1);
            d.setId(901L);
            d.setOrderNo("166-2026-00901");
            d.setStatus(OrderStatus.CREATED);
            return d;
        });
        when(quotes.quote(any(OrderDto.class), anyInt()))
                .thenReturn(new PriceQuote(400, 360, 440, 390, List.of("Reys: 30 AZN sabit + 390 km × 1.1 AZN")));
        when(quotes.offer(any(), anyDouble())).thenReturn(new DiscountOffer(5, 8, List.of("İlk sifariş: 5%")));
        when(payments.cardEnabled()).thenReturn(true);
        tools = new AssistantTools(customers, planner, mock(AutopilotStore.class), json, new InMemoryPendingActions(clock),
                "ADR", null, quotes, payments);
        customer.setId(7L);
        customer.setName("Test MMC");
        customer.setStatus(CustomerStatus.ACTIVE);
        customer.setPaymentTermsDays(15);
    }

    private ObjectNode order() {
        return json.createObjectNode().put("pickup_city", "Bakı").put("pickup_address", "Binəqədi bazarı")
                .put("dest_city", "Gəncə").put("cargo_type", "DRY_GOODS").put("tons", 10).put("pickup_from", "2026-12-12");
    }

    private TurnContext ctx(String id) {
        return new TurnContext(customer, "sifariş", id);
    }

    @Test
    void quoteShowsRangeBaseDiscountAndHiddenLimit() {
        ToolResult r = tools.run(ctx("q1"), "quote_price", order());
        assertThat(r.error()).isFalse();
        assertThat(r.text()).contains("~400 AZN", "360–440", "əsas 5%", "~380 AZN", "İlk sifariş", "ən çox 8%", "MÜŞTƏRİYƏ DEMƏ",
                "kartla onlayn", "15 gün");

        when(quotes.offer(any(), anyDouble())).thenReturn(new DiscountOffer(0, 0, List.of("Gecikmiş ödəniş var")));
        assertThat(tools.run(ctx("q2"), "quote_price", order()).text()).contains("əlavə endirim mümkün deyil", "Gecikmiş");
    }

    @Test
    void draftCarriesPriceDiscountAndPaymentChoice() {
        ObjectNode in = order().put("payment_method", "CASH").put("payer", "RECEIVER").put("discount_percent", 7);
        ToolResult r = tools.run(ctx("d1"), "create_order", in);
        assertThat(r.text()).contains("Təxmini qiymət: ~372 AZN", "endirimsiz 400 AZN, endirim 7%", "Ödəniş: nağd, alan tərəf ödəyir");

        PendingAction a = tools.current(customer);
        tools.confirm(customer, a.id());
        ArgumentCaptor<OrderDto> dto = ArgumentCaptor.forClass(OrderDto.class);
        verify(customers).createOrder(eq(customer), dto.capture(), eq(7.0));
        assertThat(dto.getValue().getPaymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(dto.getValue().getPayer()).isEqualTo(Payer.RECEIVER);
    }

    @Test
    void tooBigDiscountIsCappedAndModelIsTold() {
        ToolResult r = tools.run(ctx("d2"), "create_order", order().put("discount_percent", 20));
        assertThat(r.text()).contains("istənilən 20% endirim mümkün deyil", "8% tətbiq olundu", "endirim 8%");
        // Səhv üsul: ApiException (AssistantService onu modelə xəta kimi qaytarır)
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> tools.run(ctx("d3"), "create_order", order().put("payment_method", "BITCOIN")))
                .hasMessageContaining("payment_method");
    }

    @Test
    void debtListAndPaymentLink() {
        Instant now = clock.instant();
        var overdue = new CustomerLedger.Unpaid(31, "166-2026-00031", "DELIVERED", 250, "BANK_TRANSFER",
                now.minusSeconds(40L * 86400), now.minusSeconds(25L * 86400));
        var open = new CustomerLedger.Unpaid(32, "166-2026-00032", "IN_TRANSIT", 300, "CASH", null, null);
        when(payments.summary(customer)).thenReturn(new PaymentService.Summary(550, 250, 15, "AZN", List.of(overdue, open)));
        String text = tools.run(ctx("p1"), "payment_status", json.createObjectNode()).text();
        assertThat(text).contains("BORC: 550 AZN", "VAXTI KEÇMİŞ 250 AZN", "GECİKİB", "hələ çatdırılmayıb", "payment_link");

        when(payments.summary(customer)).thenReturn(new PaymentService.Summary(0, 0, 0, "AZN", List.of()));
        assertThat(tools.run(ctx("p2"), "payment_status", json.createObjectNode()).text()).contains("borc 0");

        when(payments.startCard(customer, 32L)).thenReturn(new PaymentService.Link("https://pay.test/x", 300, "AZN", "166-2026-00032"));
        assertThat(tools.run(ctx("p3"), "payment_link", json.createObjectNode().put("order_id", 32)).text())
                .contains("https://pay.test/x", "300 AZN", "Kart məlumatlarını");
        assertThat(tools.run(ctx("p4"), "payment_link", json.createObjectNode()).error()).isTrue();
    }

    @Test
    void withoutPricingServicesToolsExplainThemselves() {
        AssistantTools bare = new AssistantTools(customers, mock(FleetPlanner.class), mock(AutopilotStore.class), json,
                new InMemoryPendingActions(clock), "ADR");
        assertThat(bare.run(ctx("b1"), "quote_price", order()).error()).isTrue();
        assertThat(bare.run(ctx("b2"), "payment_status", json.createObjectNode()).error()).isTrue();
        assertThat(bare.run(ctx("b3"), "payment_link", json.createObjectNode().put("order_id", 1)).error()).isTrue();
    }

    @Test
    void agreedDiscountUpdatesTheWaitingDraft() {
        assertThat(tools.run(ctx("s0"), "set_discount", json.createObjectNode().put("percent", 6)).text()).contains("LAYİHƏ YOXDUR");

        tools.run(ctx("s1"), "create_order", order());
        PendingAction before = tools.current(customer);
        assertThat(before.summary()).contains("~380 AZN", "endirim 5%");

        ToolResult r = tools.run(ctx("s2"), "set_discount", json.createObjectNode().put("percent", 7));
        assertThat(r.text()).contains("LAYİHƏ YENİLƏNDİ", "~372 AZN", "endirim 7%");
        PendingAction after = tools.current(customer);
        assertThat(after.id()).isNotEqualTo(before.id());
        assertThat(after.summary()).contains("~372 AZN").doesNotContain("~380 AZN").contains("Ödəniş:");

        // Limitdən çox: 8%-ə salınır, model "ən yaxşı təklif" deməlidir
        assertThat(tools.run(ctx("s3"), "set_discount", json.createObjectNode().put("percent", 12)).text())
                .contains("endirim 8%", "ən yaxşı təklif");
        assertThat(tools.run(ctx("s4"), "set_discount", json.createObjectNode()).error()).isTrue();

        // Təsdiqdə yeni endirim gedir
        tools.confirm(customer, tools.current(customer).id());
        verify(customers).createOrder(eq(customer), any(OrderDto.class), eq(8.0));
    }

    @Test
    void liveSupportOffersOperatorWithoutCreatingTicket() {
        OrderDto mine = new OrderDto();
        mine.setId(55L);
        mine.setOrderNo("166-2026-00055");
        when(customers.myOrder(customer, 55L)).thenReturn(mine);

        ToolResult r = tools.run(ctx("s1"), "live_support", json.createObjectNode().put("topic", "DAMAGE").put("stage", "UNLOADING")
                .put("order_id", 55).put("summary", "Boşaltmada qutular sınıb"));
        assertThat(r.error()).isFalse();
        assertThat(r.support()).isNotNull();
        assertThat(r.support().topic()).isEqualTo("DAMAGE");
        assertThat(r.support().stage()).isEqualTo("UNLOADING");
        assertThat(r.support().orderNo()).isEqualTo("166-2026-00055");
        assertThat(r.support().ask()).isFalse();
        assertThat(r.text()).contains("Canlı dəstəyə qoşul");

        // Naməlum mövzu → müştəri özü seçir; mərhələ yalnız zərərdə; ask → "Kömək edə bildim?"
        ToolResult ask = tools.run(ctx("s2"), "live_support", json.createObjectNode().put("topic", "OTHER").put("stage", "LOADING")
                .put("summary", "x".repeat(1500)).put("ask", true));
        assertThat(ask.support().topic()).isNull();
        assertThat(ask.support().stage()).isNull();
        assertThat(ask.support().orderId()).isNull();
        assertThat(ask.support().summary()).hasSize(1000);
        assertThat(ask.support().ask()).isTrue();
        assertThat(ask.text()).contains("Kömək edə bildim");
    }
}
