package az.freight.payment;

import az.freight.entity.Customer;
import az.freight.entity.Order;
import az.freight.enums.OrderEventType;
import az.freight.enums.OrderStatus;
import az.freight.enums.PaymentMethod;
import az.freight.enums.PaymentStatus;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.live.LiveChange;
import az.freight.live.LiveFeed;
import az.freight.pricing.CustomerLedger;
import az.freight.pricing.QuoteService;
import az.freight.repository.CustomerRepository;
import az.freight.repository.OrderRepository;
import az.freight.service.OrderEventService;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ödənişlər. Sifarişin ödənmiş məbləği ləğv olunmamış uğurlu ödənişlərin cəmidir: qiymətdən azdırsa PARTIAL, tamdırsa PAID.
 * Provayderin bildirişi təkrar gəlsə də ikinci dəfə yazılmır. Kartla məbləğ həmişə serverdəki qalıq borcdur,
 * müştəri və ya model göndərə bilməz. Səhv qeyd silinmir, səbəbi ilə ləğv olunur (storno).
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Eyni məbləğli açıq link bu müddətdə təkrar istifadə olunur (hər klikdə yeni link yaranmasın). */
    private static final Duration REUSE = Duration.ofMinutes(30);
    static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    private static final double CENT = 0.005;

    private final PaymentRepository payments;
    private final OrderRepository orders;
    private final CustomerRepository customers;
    private final OrderEventService events;
    private final ActiveGateway gateway;
    private final QuoteService quotes;

    public PaymentService(PaymentRepository payments, OrderRepository orders, CustomerRepository customers,
                          OrderEventService events, ActiveGateway gateway, QuoteService quotes) {
        this.payments = payments;
        this.orders = orders;
        this.customers = customers;
        this.events = events;
        this.gateway = gateway;
        this.quotes = quotes;
    }

    public boolean cardEnabled() {
        return gateway.get().isPresent();
    }

    public record Link(String url, double amount, String currency, String orderNo) { }

    /** Müştəri kartla ödəmək istəyir: ödəniş səhifəsinin linki. */
    @Transactional
    public Link startCard(Customer c, long orderId) {
        PaymentGateway gw = gateway.get().orElseThrow(() -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                "Kartla onlayn ödəniş hələ qoşulmayıb. Nağd və ya bank köçürməsi ilə ödəyə bilərsiniz"));
        Order o = orders.findForUpdate(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        if (!c.getId().equals(o.getCustomerId())) throw ResourceNotFoundException.of("Sifariş", orderId);
        requirePayable(o);
        double due = remaining(o);

        Instant now = Instant.now();
        for (Payment p : payments.findByOrderIdOrderByIdDesc(orderId)) {
            if (Payment.PENDING.equals(p.getStatus()) && p.getCheckoutUrl() != null && Math.abs(p.getAmount() - due) < CENT
                    && p.getCreatedAt().isAfter(now.minus(REUSE))) {
                return new Link(p.getCheckoutUrl(), p.getAmount(), p.getCurrency(), o.getOrderNo());
            }
        }
        Payment p = new Payment();
        p.setOrderId(o.getId());
        p.setCustomerId(c.getId());
        p.setAmount(due);
        p.setCurrency(o.getCurrency());
        p.setMethod(PaymentMethod.CARD.name());
        p.setProvider(gw.name());
        p.setReference("FD" + o.getId() + "-" + HexFormat.of().formatHex(bytes(5)).toUpperCase(Locale.ROOT));
        p.setActor("CUSTOMER:" + c.getId());
        payments.saveAndFlush(p);
        PaymentGateway.Checkout co = gw.start(p, "Yükdaşıma " + o.getOrderNo());
        p.setCheckoutUrl(co.url());
        p.setProviderRef(co.providerRef());
        return new Link(co.url(), p.getAmount(), p.getCurrency(), o.getOrderNo());
    }

    /** Provayderin bildirişi (imza artıq yoxlanıb). Təkrar bildiriş heç nəyi dəyişmir. */
    @Transactional
    public void complete(PaymentGateway.Result r) {
        if (r.reference() == null) return;
        Payment p = payments.lockByReference(r.reference()).orElse(null);
        if (p == null) {
            log.warn("Naməlum ödəniş bildirişi: {}", r.reference());
            return;
        }
        if (!Payment.PENDING.equals(p.getStatus())) return;   // artıq qeyd olunub
        Order o = orders.findForUpdate(p.getOrderId()).orElseThrow();
        p.setProviderRef(r.providerRef() == null ? p.getProviderRef() : r.providerRef());
        p.setCompletedAt(Instant.now());
        if (!r.success()) {
            p.setStatus(Payment.FAILED);
            p.setMessage(cut(r.message()));
            changed(o, p);
            return;
        }
        if (r.amount() != null && Math.abs(r.amount() - p.getAmount()) > 0.01) {
            p.setStatus(Payment.FAILED);
            p.setMessage("Məbləğ uyğun gəlmir: gözlənilən " + p.getAmount() + ", gələn " + r.amount());
            log.error("Ödəniş {}: məbləğ uyğun gəlmir ({} ≠ {})", p.getReference(), r.amount(), p.getAmount());
            events.log(o.getId(), OrderEventType.NOTE, "⚠️ Kart ödənişində məbləğ uyğun gəlmir, yoxlayın (" + p.getReference() + ")", "SYSTEM");
            return;
        }
        p.setStatus(Payment.SUCCESS);
        p.setPaidOn(LocalDate.now(BAKU));
        recalc(o, p.getAmount(), "kartla onlayn", "SYSTEM");
        changed(o, p);
    }

    /** Köhnə imza: bu günün tarixi ilə. */
    @Transactional
    public Payment recordManual(long orderId, PaymentMethod method, Double amount, String note, String actor) {
        return recordManual(orderId, method, amount, null, note, actor);
    }

    /**
     * Dispetçer alınmış pulu qeyd edir: nağd, bank köçürməsi və ya kart (POS terminal). Qismən ödəniş olar,
     * amma qalıq borcdan çox olmaz. amount boşdursa — qalığın hamısı.
     *
     * @param paidOn pulun alındığı gün (gələcək ola bilməz); boşdursa bu gün
     */
    @Transactional
    public Payment recordManual(long orderId, PaymentMethod method, Double amount, LocalDate paidOn, String note, String actor) {
        Order o = orders.findForUpdate(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        requirePayable(o);
        if (method == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Ödəniş üsulunu seçin");
        double due = remaining(o);
        double paid = amount == null ? due : round(amount);
        if (!(paid > 0)) throw new ApiException(HttpStatus.BAD_REQUEST, "Məbləğ müsbət olmalıdır");
        if (paid > due + CENT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Məbləğ qalıq borcdan çoxdur (" + fmt(due) + " " + o.getCurrency() + ")");
        }
        LocalDate today = LocalDate.now(BAKU);
        LocalDate day = paidOn == null ? today : paidOn;
        if (day.isAfter(today)) throw new ApiException(HttpStatus.BAD_REQUEST, "Ödəniş tarixi gələcəkdə ola bilməz");
        Payment p = new Payment();
        p.setOrderId(o.getId());
        p.setCustomerId(o.getCustomerId());
        p.setAmount(paid);
        p.setCurrency(o.getCurrency());
        p.setMethod(method.name());
        p.setProvider("MANUAL");
        p.setStatus(Payment.SUCCESS);
        p.setReference("M" + o.getId() + "-" + HexFormat.of().formatHex(bytes(5)).toUpperCase(Locale.ROOT));
        p.setMessage(cut(note));
        p.setActor(actor);
        p.setCompletedAt(Instant.now());
        p.setPaidOn(day);
        payments.save(p);
        recalc(o, paid, switch (method) {
            case CASH -> "nağd";
            case BANK_TRANSFER -> "bank köçürməsi";
            case CARD -> "kart (terminal)";
        }, actor);
        changed(o, p);
        return p;
    }

    /** Səhv qeyd olunmuş ödənişi ləğv edir (silinmir). Kartla onlayn ödənişin pulu provayderin kabinetindən qaytarılmalıdır. */
    @Transactional
    public Payment voidPayment(long orderId, long paymentId, String reason, String actor) {
        Order o = orders.findForUpdate(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        Payment p = payments.findById(paymentId).orElseThrow(() -> ResourceNotFoundException.of("Ödəniş", paymentId));
        if (!p.getOrderId().equals(orderId)) throw ResourceNotFoundException.of("Ödəniş", paymentId);
        if (!p.counts()) throw new ApiException(HttpStatus.CONFLICT, "Bu ödəniş artıq ləğv olunub və ya uğursuzdur");
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "Ləğvin səbəbini yazın");
        p.setVoidedAt(Instant.now());
        p.setVoidReason(cut(why.length() > 300 ? why.substring(0, 300) : why));
        p.setVoidedBy(actor);
        recalc(o, 0, null, actor);
        events.log(o.getId(), OrderEventType.NOTE, "Ödəniş ləğv olundu: " + fmt(p.getAmount()) + " " + p.getCurrency() + " (" + why + ")"
                + ("MANUAL".equals(p.getProvider()) ? "" : ". Pulu ödəniş provayderinin kabinetindən qaytarın"), actor);
        changed(o, p);
        return p;
    }

    /** Dispetçer yekun qiyməti dəyişir (yalnız ödənilməmiş sifarişdə). Açıq kart linkləri köhnə məbləğlə qalır və işləmir. */
    @Transactional
    public Order setPrice(long orderId, double price, String reason, String actor) {
        Order o = orders.findForUpdate(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        if (o.getPaymentStatus() == PaymentStatus.PAID) throw new ApiException(HttpStatus.CONFLICT, "Sifariş artıq ödənilib");
        if (!(price > 0)) throw new ApiException(HttpStatus.BAD_REQUEST, "Qiymət müsbət olmalıdır");
        double paid = o.getPaidAmount() == null ? 0 : o.getPaidAmount();
        if (price + CENT < paid) {
            throw new ApiException(HttpStatus.CONFLICT, "Qiymət artıq ödənilmiş məbləğdən (" + fmt(paid) + ") az ola bilməz");
        }
        Double old = o.getPrice();
        o.setPrice(Math.round(price * 100) / 100.0);
        for (Payment p : payments.findByOrderIdOrderByIdDesc(orderId)) {
            if (Payment.PENDING.equals(p.getStatus())) {
                p.setStatus(Payment.FAILED);
                p.setMessage("Qiymət dəyişdi, link etibarsızdır");
                p.setCompletedAt(Instant.now());
            }
        }
        events.log(o.getId(), OrderEventType.NOTE, "Qiymət: " + (old == null ? "—" : fmt(old)) + " → " + fmt(o.getPrice()) + " "
                + o.getCurrency() + (reason == null || reason.isBlank() ? "" : " (" + reason.trim() + ")"), actor);
        recalc(o, 0, null, actor);   // qismən ödənilmişdisə, yeni qiymətlə tam ödənmiş ola bilər
        LiveFeed.record(new LiveChange("PAYMENT", o.getId(), o.getId(), null, o.getCustomerId(), null, "UPDATED"));
        return o;
    }

    public List<Payment> history(long orderId) {
        return payments.findByOrderIdOrderByIdDesc(orderId);
    }

    /**
     * Müştərinin borcu.
     *
     * @param total    ödənilməmiş (qiyməti təsdiqlənmiş) sifarişlərin cəmi
     * @param overdue  vaxtı keçmiş hissə
     */
    public record Summary(double total, double overdue, int termsDays, String currency, List<CustomerLedger.Unpaid> orders) { }

    @Transactional(readOnly = true)
    public Summary summary(Customer c) {
        Customer fresh = customers.findById(c.getId()).orElse(c);
        List<CustomerLedger.Unpaid> unpaid = quotes.unpaid(fresh);
        Instant now = quotes.now();
        double total = unpaid.stream().mapToDouble(CustomerLedger.Unpaid::amount).sum();
        double overdue = unpaid.stream().filter(u -> u.overdue(now)).mapToDouble(CustomerLedger.Unpaid::amount).sum();
        return new Summary(round(total), round(overdue), fresh.getPaymentTermsDays(), "AZN", unpaid);
    }

    // ------------------------------------------------------------ köməkçilər

    private static void requirePayable(Order o) {
        if (o.getStatus() == OrderStatus.CANCELLED) throw new ApiException(HttpStatus.CONFLICT, "Sifariş ləğv olunub");
        if (o.getPaymentStatus() == PaymentStatus.PAID) throw new ApiException(HttpStatus.CONFLICT, "Sifariş artıq ödənilib");
        if (o.getPrice() == null || o.getPrice() <= 0) {
            throw new ApiException(HttpStatus.CONFLICT, "Yekun qiymət hələ təsdiqlənməyib: dispetçer qiyməti qoyandan sonra ödəmək olar");
        }
    }

    /** Qalıq borc (qiymət - ödənilmiş). */
    static double remaining(Order o) {
        double paid = o.getPaidAmount() == null ? 0 : o.getPaidAmount();
        return round(Math.max(0, o.getPrice() - paid));
    }

    /**
     * Ödənmiş məbləği ödənişlərdən yenidən hesablayır və statusu yeniləyir.
     *
     * @param amount yeni ödəniş (hadisə mətni üçün); 0 — yalnız yenidən hesablama
     */
    private void recalc(Order o, double amount, String how, String actor) {
        List<Payment> list = payments.findByOrderIdOrderByIdDesc(o.getId());
        double paid = round(list.stream().filter(Payment::counts).mapToDouble(Payment::getAmount).sum());
        PaymentStatus before = o.getPaymentStatus();
        o.setPaidAmount(paid > 0 ? paid : null);
        if (o.getPrice() != null && paid > 0 && paid + CENT >= o.getPrice()) {
            o.setPaymentStatus(PaymentStatus.PAID);
            if (before != PaymentStatus.PAID) o.setPaidAt(Instant.now());
        } else {
            o.setPaymentStatus(paid > 0 ? PaymentStatus.PARTIAL : PaymentStatus.UNPAID);
            o.setPaidAt(null);
        }
        if (how != null) {
            String rest = o.getPaymentStatus() == PaymentStatus.PARTIAL ? ", qalıq " + fmt(remaining(o)) + " " + o.getCurrency() : "";
            events.log(o.getId(), OrderEventType.NOTE, "💳 Ödəniş alındı: " + fmt(amount) + " " + o.getCurrency() + " (" + how + ")" + rest, actor);
        }
    }

    /** Hesablar səhifəsi və müştəri kabineti dərhal yenilənsin. */
    private static void changed(Order o, Payment p) {
        LiveFeed.record(new LiveChange("PAYMENT", p.getId(), o.getId(), null, o.getCustomerId(), null, "UPDATED"));
    }

    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    private static String cut(String s) {
        return s == null ? null : s.length() > 500 ? s.substring(0, 500) : s;
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v);
    }
}
