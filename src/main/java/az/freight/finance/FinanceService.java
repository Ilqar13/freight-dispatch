package az.freight.finance;

import az.freight.entity.Customer;
import az.freight.entity.Order;
import az.freight.enums.OrderStatus;
import az.freight.enums.PaymentMethod;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.payment.Payment;
import az.freight.payment.PaymentService;
import az.freight.repository.CustomerRepository;
import az.freight.repository.OrderRepository;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hesablar (hesab-faktura). Hər çatdırılmış sifariş bir hesabdır: tarixi — çatdırılma günü, son ödəniş günü —
 * tarix + müştərinin ödəniş müddəti. Ödənişlər {@link PaymentService}-dədir (qismən ödəniş, ləğv); burada yalnız
 * siyahılar, borc xülasəsi, borclular və satıcının rekvizitləri.
 * <p>Status: NO_PRICE (qiymət yoxdur), PAID, OVERDUE (son tarix + 3 gün güzəşt keçib), PARTIAL, UNPAID.
 * Daşıma haqqını alıcı ödəyirsə (RECEIVER), hesab müştərinin borcuna və borclular siyahısına düşmür.
 */
@Service
public class FinanceService {

    /** Son tarixdən sonra güzəşt (CustomerLedger ilə eyni). */
    static final int GRACE_DAYS = 3;

    private static final String BAKU_DAY = "(o.delivered_at AT TIME ZONE 'Asia/Baku')::date";
    private static final String TODAY = "(now() AT TIME ZONE 'Asia/Baku')::date";

    /** Bütün hesablar (x) — filtr və səhifələmə bunun üstündən. */
    private static final String INVOICES = """
            WITH s AS (SELECT start_on FROM finance_settings WHERE id = 1),
            inv AS (
                SELECT o.id AS order_id, o.order_no, o.customer_id, coalesce(c.name, o.customer_name) AS customer_name,
                       o.price AS amount, coalesce(o.paid_amount, 0) AS paid, o.currency, coalesce(o.payer, 'SENDER') AS payer,
                       %1$s AS issued_on, %1$s + coalesce(c.payment_terms_days, 0) AS due_on, o.reference_no
                FROM orders o LEFT JOIN customer c ON c.id = o.customer_id LEFT JOIN s ON true
                WHERE o.status = 'DELIVERED' AND o.delivered_at IS NOT NULL AND (s.start_on IS NULL OR %1$s >= s.start_on)
            ),
            x AS (
                SELECT inv.*,
                       CASE WHEN amount IS NULL THEN NULL ELSE greatest(round((amount - paid)::numeric, 2), 0)::double precision END AS remaining,
                       CASE WHEN amount IS NULL THEN 'NO_PRICE'
                            WHEN amount - paid <= 0.005 THEN 'PAID'
                            WHEN %2$s > due_on + %3$d THEN 'OVERDUE'
                            WHEN paid > 0 THEN 'PARTIAL'
                            ELSE 'UNPAID' END AS status
                FROM inv
            )
            """.formatted(BAKU_DAY, TODAY, GRACE_DAYS);

    private final JdbcTemplate jdbc;
    private final OrderRepository orders;
    private final CustomerRepository customers;
    private final PaymentService payments;

    public FinanceService(JdbcTemplate jdbc, OrderRepository orders, CustomerRepository customers, PaymentService payments) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.customers = customers;
        this.payments = payments;
    }

    // ------------------------------------------------------------------ siyahılar

    /**
     * @param invoiceNo  HF-{sifariş nömrəsi}
     * @param remaining  qalıq borc; qiymət yoxdursa null
     */
    public record InvoiceRow(long orderId, String orderNo, String invoiceNo, String status, LocalDate issuedOn, LocalDate dueOn,
                             Double amount, double paid, Double remaining, String currency, String payer,
                             Long customerId, String customerName) { }

    public record Page(List<InvoiceRow> rows, long total) { }

    private static final RowMapper<InvoiceRow> ROW = (rs, i) -> new InvoiceRow(
            rs.getLong("order_id"), rs.getString("order_no"), invoiceNo(rs.getString("order_no"), rs.getLong("order_id")),
            rs.getString("status"), day(rs, "issued_on"), day(rs, "due_on"), dbl(rs, "amount"), rs.getDouble("paid"),
            dbl(rs, "remaining"), rs.getString("currency"), rs.getString("payer"), (Long) rs.getObject("customer_id"),
            rs.getString("customer_name"));

    /**
     * Dispetçer: filter — OPEN (qalığı var), OVERDUE, NO_PRICE, PAID, ALL; q — sifariş nömrəsi, müştəri, istinad.
     */
    @Transactional(readOnly = true)
    public Page invoices(String filter, Long customerId, String q, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        switch (filter == null ? "ALL" : filter.toUpperCase(Locale.ROOT)) {
            case "OPEN" -> where.append(" AND status IN ('UNPAID', 'PARTIAL', 'OVERDUE')");
            case "OVERDUE" -> where.append(" AND status = 'OVERDUE'");
            case "NO_PRICE" -> where.append(" AND status = 'NO_PRICE'");
            case "PAID" -> where.append(" AND status = 'PAID'");
            case "ALL" -> { }
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "Naməlum süzgəc: " + filter);
        }
        if (customerId != null) {
            where.append(" AND customer_id = ?");
            args.add(customerId);
        }
        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            where.append(" AND (lower(order_no) LIKE ? OR lower(customer_name) LIKE ? OR lower(coalesce(reference_no, '')) LIKE ?)");
            args.add(like);
            args.add(like);
            args.add(like);
        }
        return page(where.toString(), args, page, size);
    }

    /** Müştəri: öz hesabları. */
    @Transactional(readOnly = true)
    public Page invoicesOf(Customer c, int page, int size) {
        List<Object> args = new ArrayList<>();
        args.add(c.getId());
        return page(" WHERE customer_id = ?", args, page, size);
    }

    private Page page(String where, List<Object> args, int page, int size) {
        Long total = jdbc.queryForObject(INVOICES + "SELECT count(*) FROM x" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<InvoiceRow> rows = jdbc.query(INVOICES + "SELECT * FROM x" + where + " ORDER BY issued_on DESC, order_id DESC LIMIT ? OFFSET ?",
                ROW, pageArgs.toArray());
        return new Page(rows, total == null ? 0 : total);
    }

    // ------------------------------------------------------------------ xülasə

    /** Valyuta üzrə borc: debt — açıq hesabların qalığı, overdue — onun vaxtı keçmiş hissəsi, invoices — açıq hesab sayı. */
    public record Debt(String currency, double debt, double overdue, long invoices) { }

    /** @param noPrice qiyməti yazılmamış çatdırılmış sifarişlər (hesab çıxarmaq olmur) */
    public record Summary(List<Debt> debts, long noPrice) { }

    @Transactional(readOnly = true)
    public Summary summary() {
        Long noPrice = jdbc.queryForObject(INVOICES + "SELECT count(*) FROM x WHERE status = 'NO_PRICE'", Long.class);
        return new Summary(debts(" AND true", List.of()), noPrice == null ? 0 : noPrice);
    }

    @Transactional(readOnly = true)
    public Summary summaryOf(Customer c) {
        return new Summary(debts(" AND customer_id = ? AND payer <> 'RECEIVER'", List.of(c.getId())), 0);
    }

    private List<Debt> debts(String extra, List<Object> args) {
        return jdbc.query(INVOICES + """
                SELECT currency, sum(remaining) AS debt, coalesce(sum(remaining) FILTER (WHERE status = 'OVERDUE'), 0) AS overdue,
                       count(*) AS n
                FROM x WHERE status IN ('UNPAID', 'PARTIAL', 'OVERDUE')""" + extra + " GROUP BY currency ORDER BY currency",
                (rs, i) -> new Debt(rs.getString("currency"), round(rs.getDouble("debt")), round(rs.getDouble("overdue")), rs.getLong("n")),
                args.toArray());
    }

    public record Debtor(long customerId, String name, double debt, double overdue, long invoices, String currency, Double creditLimit) { }

    /** Borcu olan müştərilər: əvvəlcə vaxtı keçmiş borcu çox olanlar. */
    @Transactional(readOnly = true)
    public List<Debtor> debtors() {
        return jdbc.query(INVOICES + """
                SELECT x.customer_id, max(x.customer_name) AS name, x.currency, sum(x.remaining) AS debt,
                       coalesce(sum(x.remaining) FILTER (WHERE x.status = 'OVERDUE'), 0) AS overdue, count(*) AS n,
                       max(c.credit_limit) AS credit_limit
                FROM x JOIN customer c ON c.id = x.customer_id
                WHERE x.status IN ('UNPAID', 'PARTIAL', 'OVERDUE') AND x.payer <> 'RECEIVER'
                GROUP BY x.customer_id, x.currency
                ORDER BY overdue DESC, debt DESC
                LIMIT 200""",
                (rs, i) -> new Debtor(rs.getLong("customer_id"), rs.getString("name"), round(rs.getDouble("debt")),
                        round(rs.getDouble("overdue")), rs.getLong("n"), rs.getString("currency"), dbl(rs, "credit_limit")));
    }

    // ------------------------------------------------------------------ bir hesab

    public record Seller(String sellerName, String taxId, String address, String phone, String bankName, String bankAccount,
                         Double vatPercent, String footer) { }

    public record Buyer(String name, String taxId, String address, String contact, String phone, String bankName, String bankAccount) { }

    public record ServiceLine(String pickupAddress, String destAddress, String cargoType, double tons, String referenceNo) { }

    public record PaymentLine(long id, double amount, String method, LocalDate paidOn, String note, String createdBy,
                              Instant voidedAt, String voidReason) { }

    public record InvoiceDetail(InvoiceRow invoice, Seller seller, Buyer buyer, ServiceLine service, List<PaymentLine> payments) { }

    @Transactional(readOnly = true)
    public InvoiceDetail detail(long orderId) {
        return build(orderId);
    }

    @Transactional(readOnly = true)
    public InvoiceDetail detailOf(Customer c, long orderId) {
        Order o = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Hesab", orderId));
        if (!c.getId().equals(o.getCustomerId())) throw ResourceNotFoundException.of("Hesab", orderId);
        return build(orderId);
    }

    @Transactional
    public InvoiceDetail addPayment(long orderId, PaymentMethod method, Double amount, LocalDate paidOn, String note, String actor) {
        requireInvoice(orderId);
        payments.recordManual(orderId, method, amount, paidOn, note, actor);
        return build(orderId);
    }

    @Transactional
    public InvoiceDetail setPrice(long orderId, double price, String actor) {
        requireInvoice(orderId);
        payments.setPrice(orderId, price, "Hesablar", actor);
        return build(orderId);
    }

    @Transactional
    public InvoiceDetail voidPayment(long orderId, long paymentId, String reason, String actor) {
        requireInvoice(orderId);
        payments.voidPayment(orderId, paymentId, reason, actor);
        return build(orderId);
    }

    private void requireInvoice(long orderId) {
        Order o = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Hesab", orderId));
        if (o.getStatus() != OrderStatus.DELIVERED) {
            throw new ApiException(HttpStatus.CONFLICT, "Hesab yük çatdırılandan sonra yaranır");
        }
    }

    private InvoiceDetail build(long orderId) {
        orders.flush();   // ödəniş/qiymət dəyişikliyi JDBC sorğusundan əvvəl bazaya yazılsın (eyni tranzaksiya)
        List<InvoiceRow> found = jdbc.query(INVOICES + "SELECT * FROM x WHERE order_id = ?", ROW, orderId);
        Order o = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Hesab", orderId));
        if (found.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, o.getStatus() == OrderStatus.DELIVERED
                    ? "Bu sifariş hesablar başlanğıc tarixindən əvvəl çatdırılıb" : "Hesab yük çatdırılandan sonra yaranır");
        }
        Settings s = settings();
        Seller seller = new Seller(s.sellerName(), s.taxId(), s.address(), s.phone(), s.bankName(), s.bankAccount(), s.vatPercent(), s.footer());
        Customer c = o.getCustomerId() == null ? null : customers.findById(o.getCustomerId()).orElse(null);
        Buyer buyer = c == null
                ? new Buyer(o.getCustomerName(), o.getTaxId(), null, o.getContactName(), o.getContactPhone(), null, null)
                : new Buyer(c.getName(), c.getTaxId(), c.getLegalAddress(), c.getContactName(), c.getPhone(), c.getBankName(), c.getBankAccount());
        ServiceLine service = new ServiceLine(o.getPickupAddress(), o.getDestAddress(),
                o.getCargoType() == null ? null : o.getCargoType().name(), o.getTons(), o.getReferenceNo());
        List<PaymentLine> lines = payments.history(orderId).stream()
                .filter(p -> Payment.SUCCESS.equals(p.getStatus()))
                .map(p -> new PaymentLine(p.getId(), p.getAmount(), p.getMethod(),
                        p.getPaidOn() != null ? p.getPaidOn() : p.getCompletedAt() == null ? null
                                : p.getCompletedAt().atZone(java.time.ZoneId.of("Asia/Baku")).toLocalDate(),
                        p.getMessage(), "MANUAL".equals(p.getProvider()) ? p.getActor() : "Onlayn (" + p.getProvider() + ")",
                        p.getVoidedAt(), p.getVoidReason()))
                .toList();
        return new InvoiceDetail(found.get(0), seller, buyer, service, lines);
    }

    // ------------------------------------------------------------------ rekvizitlər

    /** @param startOn bu gündən əvvəl çatdırılan sifarişlər "Hesablar"da göstərilmir (köhnə, sistemdən kənar hesablaşma) */
    public record Settings(String sellerName, String taxId, String address, String phone, String bankName, String bankAccount,
                           Double vatPercent, LocalDate startOn, String footer) { }

    @Transactional(readOnly = true)
    public Settings settings() {
        List<Settings> list = jdbc.query("""
                SELECT seller_name, tax_id, address, phone, bank_name, bank_account, vat_percent, start_on, footer
                FROM finance_settings WHERE id = 1""",
                (rs, i) -> new Settings(rs.getString("seller_name"), rs.getString("tax_id"), rs.getString("address"),
                        rs.getString("phone"), rs.getString("bank_name"), rs.getString("bank_account"), dbl(rs, "vat_percent"),
                        day(rs, "start_on"), rs.getString("footer")));
        return list.isEmpty() ? new Settings(null, null, null, null, null, null, null, null, null) : list.get(0);
    }

    @Transactional
    public Settings saveSettings(Settings s, String actor) {
        if (s.vatPercent() != null && (s.vatPercent() < 0 || s.vatPercent() > 50)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ƏDV 0-50% arasında olmalıdır");
        }
        if (s.taxId() != null && !s.taxId().isBlank() && !s.taxId().trim().matches("\\d{10}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VÖEN 10 rəqəm olmalıdır");
        }
        jdbc.update("""
                INSERT INTO finance_settings (id, seller_name, tax_id, address, phone, bank_name, bank_account, vat_percent, start_on,
                                              footer, updated_at, updated_by)
                VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), ?)
                ON CONFLICT (id) DO UPDATE SET seller_name = excluded.seller_name, tax_id = excluded.tax_id, address = excluded.address,
                    phone = excluded.phone, bank_name = excluded.bank_name, bank_account = excluded.bank_account,
                    vat_percent = excluded.vat_percent, start_on = excluded.start_on, footer = excluded.footer,
                    updated_at = now(), updated_by = excluded.updated_by""",
                text(s.sellerName(), 200), text(s.taxId(), 20), text(s.address(), 300), text(s.phone(), 40), text(s.bankName(), 150),
                text(s.bankAccount(), 60), s.vatPercent(), s.startOn() == null ? null : Date.valueOf(s.startOn()), text(s.footer(), 500),
                actor);
        return settings();
    }

    // ------------------------------------------------------------------ köməkçilər

    static String invoiceNo(String orderNo, long orderId) {
        return "HF-" + (orderNo != null && !orderNo.isBlank() ? orderNo : String.valueOf(orderId));
    }

    private static LocalDate day(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static Double dbl(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static String text(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
