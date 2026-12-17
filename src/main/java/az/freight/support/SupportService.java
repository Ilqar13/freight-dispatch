package az.freight.support;

import az.freight.entity.Customer;
import az.freight.entity.Order;
import az.freight.entity.StaffUser;
import az.freight.enums.OrderStatus;
import az.freight.enums.StaffRole;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.live.LiveChange;
import az.freight.live.LiveFeed;
import az.freight.media.MediaFile;
import az.freight.media.MediaKind;
import az.freight.media.MediaStore;
import az.freight.notification.NotificationService;
import az.freight.payment.PaymentService;
import az.freight.repository.CustomerRepository;
import az.freight.repository.OrderRepository;
import az.freight.repository.StaffUserRepository;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Canlı dəstək. Köməkçi həll edə bilmədikdə müştəri müraciət açır (mövzu: qiymət, çatdırılma, zərər).
 * <ul>
 *   <li>Müraciət boş operatora avtomatik düşür (bir neçəsi boşdursa təsadüfi); hamısı məşğuldursa növbədə gözləyir.</li>
 *   <li>Operator onlayndır — son 90 saniyədə siqnal göndərib və "Boşam"dadır. Eyni anda bir söhbət aparır.</li>
 *   <li>Operator müəyyən vaxtda cavab yazmasa fasiləyə keçirilir, müraciət növbəyə qayıdır ({@link SupportScheduler}).</li>
 *   <li>Operator son yazıb, müştəri uzun müddət susursa söhbət avtomatik bağlanır ("Müştəri gözləsin" işarəsi bunu dayandırır).</li>
 *   <li>Qiymət müraciəti bağlananda yazışmadakı razılaşma yoxlanılır ({@link SupportPriceCheck}).</li>
 * </ul>
 */
@Service
public class SupportService {

    static final Set<String> TOPICS = Set.of("PRICE", "DELIVERY", "DAMAGE");
    static final Set<String> STAGES = Set.of("LOADING", "TRANSPORT", "UNLOADING", "EVACUATION");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SupportTicketRepository tickets;
    private final SupportMessageRepository messages;
    private final SupportOperatorRepository operators;
    private final CustomerRepository customers;
    private final OrderRepository orders;
    private final StaffUserRepository staff;
    private final MediaStore media;
    private final PaymentService payments;
    private final NotificationService notifications;
    private final SupportAsync async;
    private final JdbcTemplate jdbc;
    private final Duration onlineWindow;
    private final Duration replyTimeout;
    private final Duration idleClose;

    public SupportService(SupportTicketRepository tickets, SupportMessageRepository messages, SupportOperatorRepository operators,
                          CustomerRepository customers, OrderRepository orders, StaffUserRepository staff, MediaStore media,
                          PaymentService payments, NotificationService notifications, SupportAsync async, JdbcTemplate jdbc,
                          @Value("${support.online-window:90s}") Duration onlineWindow,
                          @Value("${support.reply-timeout:3m}") Duration replyTimeout,
                          @Value("${support.idle-close:10m}") Duration idleClose) {
        this.tickets = tickets;
        this.messages = messages;
        this.operators = operators;
        this.customers = customers;
        this.orders = orders;
        this.staff = staff;
        this.media = media;
        this.payments = payments;
        this.notifications = notifications;
        this.async = async;
        this.jdbc = jdbc;
        this.onlineWindow = onlineWindow;
        this.replyTimeout = replyTimeout;
        this.idleClose = idleClose;
    }

    // ================================================================== DTO

    public record VoiceDto(long id, Double seconds, String peaks, String transcript, String transcriptStatus) { }

    public record MessageDto(long id, String sender, String senderName, String body, Long imageId, Long videoId, Long videoSize,
                             VoiceDto voice, Instant createdAt) { }

    /** Müştərinin gördüyü müraciət. queuePosition — növbədə yeri (WAITING), operatorsOnline — onlayn operator varmı. */
    public record CustomerTicket(long id, String status, String topic, String stage, Long orderId, String orderNo, String summary,
                                 String operatorName, Integer queuePosition, boolean operatorsOnline, List<MessageDto> messages,
                                 Instant createdAt, Instant closedAt, String resolution) { }

    public record PriceCheck(String status, Double before, Double after, String note) { }

    public record TicketRow(long id, String status, String topic, String stage, Long customerId, String customerName,
                            Long orderId, String orderNo, String summary, String lastMessage, Instant lastMessageAt,
                            Instant createdAt, Instant closedAt, boolean mine, String assignedName, long unread, PriceCheck priceCheck) { }

    public record Previous(long id, String topic, String stage, Instant closedAt, String operatorName, String resolution) { }

    public record StaffTicket(long id, String status, String topic, String stage, String summary, Long customerId, String customerName,
                              String customerPhone, Long orderId, String orderNo, String orderStatus, String pickupAddress,
                              String destAddress, String cargoType, Double tons, Double price, String currency,
                              boolean mine, String assignedName, boolean autoClose, long unread, List<MessageDto> messages,
                              List<Previous> previous, Instant createdAt, Instant closedAt, String closedBy, String resolution,
                              PriceCheck priceCheck) { }

    public record Page(List<TicketRow> rows, long total) { }

    /** Operatorun vəziyyəti (hər 20 saniyə). activeTicketId — apardığı söhbət. */
    public record Presence(boolean operator, boolean available, Long activeTicketId) { }

    /** state: FREE, BUSY, BREAK, OFFLINE; operator deyilsə null. */
    public record OperatorRow(long staffId, String fullName, boolean operator, String state) { }

    public record Summary(long waiting, long unread) { }

    // ================================================================== müştəri

    /** Müraciət açır (açığı varsa, onu qaytarır). */
    @Transactional
    public CustomerTicket open(Customer c, String topic, String stage, Long orderId, String summary) {
        if (topic == null || !TOPICS.contains(topic)) throw new ApiException(HttpStatus.BAD_REQUEST, "Mövzu: PRICE, DELIVERY və ya DAMAGE");
        if (stage != null && !stage.isBlank() && !STAGES.contains(stage)) throw new ApiException(HttpStatus.BAD_REQUEST, "Naməlum mərhələ");
        Optional<SupportTicket> existing = tickets.findOpenByCustomer(c.getId());
        if (existing.isPresent()) return customerView(existing.get());
        if (orderId != null) {
            Order o = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
            if (!c.getId().equals(o.getCustomerId())) throw ResourceNotFoundException.of("Sifariş", orderId);
        }
        SupportTicket t = new SupportTicket();
        t.setCustomerId(c.getId());
        t.setOrderId(orderId);
        t.setTopic(topic);
        t.setStage(stage == null || stage.isBlank() ? null : stage);
        t.setSummary(cut(summary, 1000));
        t.setCustomerActiveAt(Instant.now());
        tickets.saveAndFlush(t);
        if (t.getSummary() != null) add(t, SupportMessage.CUSTOMER, c.getName(), null, t.getSummary());
        route(List.of(t));
        if (SupportTicket.WAITING.equals(t.getStatus())) {
            notifications.staffAlert(orderId, "SUPPORT", "Canlı dəstək: müştəri növbədədir",
                    c.getName() + (t.getSummary() == null ? "" : ": " + t.getSummary()));
        }
        changed(t);
        return customerView(t);
    }

    /** Açıq müraciət və ya son 24 saatda bağlanıb nəticəsi hələ oxunmamış müraciət; yoxdursa null. */
    @Transactional(readOnly = true)
    public CustomerTicket current(Customer c) {
        Optional<SupportTicket> open = tickets.findOpenByCustomer(c.getId());
        if (open.isPresent()) return customerView(open.get());
        SupportTicket last = tickets.findFirstByCustomerIdOrderByIdDesc(c.getId()).orElse(null);
        if (last == null || last.getClosedAt() == null || last.getClosedAt().isBefore(Instant.now().minus(Duration.ofDays(1)))) return null;
        long lastId = messages.findFirstByTicketIdOrderByIdDesc(last.getId()).map(SupportMessage::getId).orElse(0L);
        return last.getCustomerSeenId() < lastId ? customerView(last) : null;
    }

    @Transactional(readOnly = true)
    public CustomerTicket view(Customer c, long id) {
        return customerView(mine(c, id));
    }

    /** @param active müştəri yazır/fayl göndərir və ya söhbət ekranda açıqdır: push lazım deyil, avtomatik bağlanmasın */
    @Transactional
    public void customerSeen(Customer c, long id, long lastId, boolean active) {
        SupportTicket t = mine(c, id);
        long max = messages.findFirstByTicketIdOrderByIdDesc(id).map(SupportMessage::getId).orElse(0L);
        if (lastId > t.getCustomerSeenId()) t.setCustomerSeenId(Math.min(lastId, max));
        if (active || lastId > 0) t.setCustomerActiveAt(Instant.now());
    }

    @Transactional
    public CustomerTicket customerText(Customer c, long id, String text) {
        SupportTicket t = writable(c, id);
        String body = requireText(text);
        add(t, SupportMessage.CUSTOMER, c.getName(), null, body);
        t.setCustomerActiveAt(Instant.now());
        changed(t);
        return customerView(t);
    }

    @Transactional
    public CustomerTicket customerFile(Customer c, long id, MediaKind kind, MultipartFile file, String text) {
        SupportTicket t = writable(c, id);
        MediaFile m = media.save(kind, file, "CUSTOMER:" + c.getId());
        SupportMessage msg = add(t, SupportMessage.CUSTOMER, c.getName(), null, cut(text, 2000));
        msg.setMediaId(m.getId());
        msg.setMediaKind(kind.name());
        t.setCustomerActiveAt(Instant.now());
        changed(t);
        return customerView(t);
    }

    @Transactional
    public CustomerTicket customerVoice(Customer c, long id, MultipartFile audio) {
        SupportTicket t = writable(c, id);
        SupportMessage msg = voice(t, SupportMessage.CUSTOMER, c.getName(), null, audio, "CUSTOMER:" + c.getId());
        t.setCustomerActiveAt(Instant.now());
        changed(t);
        async.transcribeLater(msg.getId(), "CUSTOMER:" + c.getId());
        return customerView(t);
    }

    /** Müştəri "Söhbəti bitir" dedi. */
    @Transactional
    public CustomerTicket customerClose(Customer c, long id) {
        SupportTicket t = mineForUpdate(c, id);
        if (!t.open()) return customerView(t);
        close(t, "CUSTOMER", c.getName(), null, "Müştəri söhbəti bitirdi.");
        return customerView(t);
    }

    public ResponseEntity<Resource> customerMedia(Customer c, long id, long mediaId, MediaKind kind) {
        mine(c, id);
        return serve(id, mediaId, kind);
    }

    // ================================================================== dispetçer / operator

    @Transactional(readOnly = true)
    public Page list(StaffUser me, boolean closed, int page, int size) {
        String where = closed ? "t.status = 'CLOSED'" : "t.status <> 'CLOSED'";
        String order = closed ? "t.closed_at DESC, t.id DESC"
                : "(t.status = 'WAITING') DESC, (t.assigned_staff_id = ?) DESC, last_at DESC NULLS LAST, t.id DESC";
        Long total = jdbc.queryForObject("SELECT count(*) FROM support_ticket t WHERE " + where, Long.class);
        List<Object> args = new ArrayList<>();
        args.add(me.getId());
        if (!closed) args.add(me.getId());
        args.add(size);
        args.add((long) page * size);
        List<TicketRow> rows = jdbc.query("""
                SELECT t.id, t.status, t.topic, t.stage, t.customer_id, c.name AS customer_name, t.order_id, o.order_no, t.summary,
                       t.created_at, t.closed_at, t.assigned_staff_id, u.full_name AS assigned_name,
                       t.price_check, t.price_before, t.price_after, t.price_note,
                       lm.body AS last_body, lm.created_at AS last_at,
                       (SELECT count(*) FROM support_message m WHERE m.ticket_id = t.id AND m.sender = 'CUSTOMER'
                                AND m.id > t.staff_seen_id) AS unread,
                       (t.assigned_staff_id = ?) AS mine
                FROM support_ticket t
                JOIN customer c ON c.id = t.customer_id
                LEFT JOIN orders o ON o.id = t.order_id
                LEFT JOIN staff_user u ON u.id = t.assigned_staff_id
                LEFT JOIN LATERAL (SELECT m.body, m.created_at FROM support_message m WHERE m.ticket_id = t.id
                                   ORDER BY m.id DESC LIMIT 1) lm ON true
                WHERE\s""" + where + " ORDER BY " + order + " LIMIT ? OFFSET ?",
                (rs, i) -> {
                    boolean mine = rs.getBoolean("mine");
                    java.sql.Timestamp lastAt = rs.getTimestamp("last_at");
                    java.sql.Timestamp closedAt = rs.getTimestamp("closed_at");
                    String pc = rs.getString("price_check");
                    return new TicketRow(rs.getLong("id"), rs.getString("status"), rs.getString("topic"), rs.getString("stage"),
                            rs.getLong("customer_id"), rs.getString("customer_name"), (Long) rs.getObject("order_id"),
                            rs.getString("order_no"), rs.getString("summary"), rs.getString("last_body"),
                            lastAt == null ? null : lastAt.toInstant(), rs.getTimestamp("created_at").toInstant(),
                            closedAt == null ? null : closedAt.toInstant(), mine, rs.getString("assigned_name"),
                            mine ? rs.getLong("unread") : 0,
                            pc == null ? null : new PriceCheck(pc, (Double) rs.getObject("price_before"), (Double) rs.getObject("price_after"),
                                    rs.getString("price_note")));
                },
                args.toArray());
        return new Page(rows, total == null ? 0 : total);
    }

    @Transactional(readOnly = true)
    public StaffTicket view(StaffUser me, long id) {
        return staffView(me, ticket(id));
    }

    @Transactional
    public void staffSeen(StaffUser me, long id, long lastId) {
        SupportTicket t = ticket(id);
        if (!me.getId().equals(t.getAssignedStaffId())) return;
        long max = messages.findFirstByTicketIdOrderByIdDesc(id).map(SupportMessage::getId).orElse(0L);
        if (lastId > t.getStaffSeenId()) t.setStaffSeenId(Math.min(lastId, max));
    }

    /** Müraciəti götürür. Başqa operatordan almaq üçün takeover=true. */
    @Transactional
    public StaffTicket accept(StaffUser me, long id, boolean takeover) {
        SupportTicket t = tickets.findForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Müraciət", id));
        if (!t.open()) throw new ApiException(HttpStatus.CONFLICT, "Müraciət bağlanıb");
        if (me.getId().equals(t.getAssignedStaffId())) return staffView(me, t);
        if (SupportTicket.ACTIVE.equals(t.getStatus()) && !takeover) {
            throw new ApiException(HttpStatus.CONFLICT, "Müraciəti başqa operator aparır");
        }
        operators.findForUpdate(me.getId());   // eyni operatora iki müraciət düşməsin
        if (tickets.findActiveByStaff(me.getId()).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "Əvvəlcə apardığınız söhbəti bağlayın");
        }
        String before = t.getAssignedStaffId() == null ? null : name(t.getAssignedStaffId());
        assign(t, me);
        if (before != null) add(t, SupportMessage.SYSTEM, null, null, "Söhbəti " + me.getFullName() + " davam etdirir.");
        changed(t);
        return staffView(me, t);
    }

    @Transactional
    public StaffTicket staffText(StaffUser me, long id, String text) {
        SupportTicket t = myActive(me, id);
        SupportMessage m = add(t, SupportMessage.STAFF, me.getFullName(), me.getId(), requireText(text));
        t.setStaffSeenId(m.getId());
        notifyCustomer(t, m, text);
        changed(t);
        return staffView(me, t);
    }

    @Transactional
    public StaffTicket staffFile(StaffUser me, long id, MediaKind kind, MultipartFile file, String text) {
        SupportTicket t = myActive(me, id);
        MediaFile mf = media.save(kind, file, "STAFF:" + me.getId());
        SupportMessage m = add(t, SupportMessage.STAFF, me.getFullName(), me.getId(), cut(text, 2000));
        m.setMediaId(mf.getId());
        m.setMediaKind(kind.name());
        t.setStaffSeenId(m.getId());
        notifyCustomer(t, m, kind == MediaKind.VIDEO ? "🎬 Video" : "🖼 Şəkil");
        changed(t);
        return staffView(me, t);
    }

    @Transactional
    public StaffTicket staffVoice(StaffUser me, long id, MultipartFile audio) {
        SupportTicket t = myActive(me, id);
        SupportMessage m = voice(t, SupportMessage.STAFF, me.getFullName(), me.getId(), audio, "STAFF:" + me.getId());
        t.setStaffSeenId(m.getId());
        notifyCustomer(t, m, "🎤 Səs mesajı");
        changed(t);
        async.transcribeLater(m.getId(), "STAFF:" + me.getId());
        return staffView(me, t);
    }

    /** "Müştəri gözləsin": söndürüləndə müştəri susanda da söhbət açıq qalır. */
    @Transactional
    public StaffTicket autoClose(StaffUser me, long id, boolean enabled) {
        SupportTicket t = myActive(me, id);
        t.setAutoClose(enabled);
        changed(t);
        return staffView(me, t);
    }

    @Transactional
    public StaffTicket staffClose(StaffUser me, long id, String resolution) {
        SupportTicket t = tickets.findForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Müraciət", id));
        if (!t.open()) return staffView(me, t);
        if (!me.getId().equals(t.getAssignedStaffId())) throw new ApiException(HttpStatus.FORBIDDEN, "Bu müraciəti siz aparmırsınız");
        String r = cut(resolution, 500);
        if (r == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Nəticəni yazın: müştəri onu görəcək");
        close(t, "STAFF", me.getFullName(), r, "Müraciət bağlandı. Nəticə: " + r);
        return staffView(me, t);
    }

    /** Söhbət zamanı operator sifarişin qiymətini dəyişir (müştəri yazışmada görür). */
    @Transactional
    public StaffTicket setPrice(StaffUser me, long id, double price) {
        SupportTicket t = myActive(me, id);
        if (t.getOrderId() == null) throw new ApiException(HttpStatus.CONFLICT, "Müraciət sifarişə bağlı deyil");
        Order o = orders.findById(t.getOrderId()).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", t.getOrderId()));
        if (o.getStatus() == OrderStatus.CANCELLED) throw new ApiException(HttpStatus.CONFLICT, "Sifariş ləğv olunub");
        Double before = o.getPrice();
        Order updated = payments.setPrice(o.getId(), price, "canlı dəstək", me.getFullName());
        add(t, SupportMessage.SYSTEM, null, null, "Sifarişin qiyməti dəyişdi: " + money(before) + " → " + money(updated.getPrice())
                + " " + updated.getCurrency());
        t.setPriceCheck("MANUAL");   // operator özü yazıb: bağlananda AI yoxlaması lazım deyil
        changed(t);
        return staffView(me, t);
    }

    /**
     * Bağlanmış qiymət müraciətində AI-ın qərarına insanın son sözü: REVERT (dəyişikliyi geri qaytar),
     * APPROVE (razılaşdırılmış qiyməti yaz), DISMISS (qiymət dəyişməyib).
     */
    @Transactional
    public StaffTicket priceDecision(StaffUser me, long id, String action, Double price) {
        SupportTicket t = tickets.findForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Müraciət", id));
        if (t.getOrderId() == null || t.getPriceCheck() == null) throw new ApiException(HttpStatus.CONFLICT, "Qiymət yoxlaması yoxdur");
        String a = action == null ? "" : action;
        switch (a) {
            case "REVERT" -> {
                if (!"APPLIED".equals(t.getPriceCheck()) || t.getPriceBefore() == null) {
                    throw new ApiException(HttpStatus.CONFLICT, "Geri qaytarılacaq dəyişiklik yoxdur");
                }
                payments.setPrice(t.getOrderId(), t.getPriceBefore(), "AI dəyişikliyi geri qaytarıldı", me.getFullName());
                t.setPriceCheck("REVERTED");
            }
            case "APPROVE" -> {
                if (!"REVIEW".equals(t.getPriceCheck())) throw new ApiException(HttpStatus.CONFLICT, "Təsdiq gözləyən qiymət yoxdur");
                if (price == null || !(price > 0)) throw new ApiException(HttpStatus.BAD_REQUEST, "Qiyməti yazın");
                Order o = orders.findById(t.getOrderId()).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", t.getOrderId()));
                t.setPriceBefore(o.getPrice());
                payments.setPrice(t.getOrderId(), price, "canlı dəstəkdə razılaşdırılıb", me.getFullName());
                t.setPriceAfter(price);
                t.setPriceCheck("APPROVED");
            }
            case "DISMISS" -> {
                if (!"REVIEW".equals(t.getPriceCheck())) throw new ApiException(HttpStatus.CONFLICT, "Təsdiq gözləyən qiymət yoxdur");
                t.setPriceCheck("DISMISSED");
            }
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "Qərar: REVERT, APPROVE və ya DISMISS");
        }
        changed(t);
        return staffView(me, t);
    }

    public ResponseEntity<Resource> staffMedia(long id, long mediaId, MediaKind kind) {
        ticket(id);
        return serve(id, mediaId, kind);
    }

    /** Menyudakı nişan: növbədəkilər + mənim söhbətimdə oxunmamış mesajlar. */
    @Transactional(readOnly = true)
    public Summary summary(StaffUser me) {
        long waiting = tickets.countByStatus(SupportTicket.WAITING);
        long unread = tickets.findActiveByStaff(me.getId())
                .map(t -> messages.countFrom(t.getId(), SupportMessage.CUSTOMER, t.getStaffSeenId())).orElse(0L);
        return new Summary(waiting, unread);
    }

    // ------------------------------------------------------------------ operatorlar

    /** Tətbiq açıqdır (hər 20 saniyə). Operator boşdursa növbədəki müraciət ona düşür. */
    @Transactional
    public Presence presence(StaffUser me) {
        SupportOperator op = operators.findForUpdate(me.getId()).orElse(null);
        if (op == null) return new Presence(false, false, activeId(me));
        op.setLastSeenAt(Instant.now());
        operators.flush();   // marşrutlaşdırma JDBC ilə oxuyur
        if (op.isAvailable()) route(tickets.lockWaiting());
        return new Presence(true, op.isAvailable(), activeId(me));
    }

    /** Çıxış: dərhal oflayn (90 saniyə gözləmədən). */
    @Transactional
    public void leave(StaffUser me) {
        operators.findForUpdate(me.getId()).ifPresent(op -> op.setLastSeenAt(null));
    }

    @Transactional
    public Presence availability(StaffUser me, boolean available) {
        SupportOperator op = operators.findForUpdate(me.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Siz canlı dəstək operatoru deyilsiniz"));
        op.setAvailable(available);
        op.setLastSeenAt(Instant.now());
        operators.flush();
        if (available) route(tickets.lockWaiting());
        LiveFeed.record(LiveChange.of("SUPPORT", null, null, null, "UPDATED"));
        return new Presence(true, available, activeId(me));
    }

    @Transactional(readOnly = true)
    public List<OperatorRow> operators() {
        Map<Long, SupportOperator> ops = operators.findAll().stream()
                .collect(Collectors.toMap(SupportOperator::getStaffId, Function.identity()));
        Set<Long> busy = new HashSet<>();
        tickets.findActive().forEach(t -> busy.add(t.getAssignedStaffId()));
        Instant online = Instant.now().minus(onlineWindow);
        List<OperatorRow> out = new ArrayList<>();
        for (StaffUser u : staff.findAll()) {
            if (!u.isActive() || u.getRole() == StaffRole.EDITOR) continue;
            SupportOperator op = ops.get(u.getId());
            String state = null;
            if (op != null) {
                if (op.getLastSeenAt() == null || op.getLastSeenAt().isBefore(online)) state = "OFFLINE";
                else if (busy.contains(u.getId())) state = "BUSY";
                else state = op.isAvailable() ? "FREE" : "BREAK";
            }
            out.add(new OperatorRow(u.getId(), u.getFullName(), op != null, state));
        }
        out.sort((a, b) -> a.operator() != b.operator() ? (a.operator() ? -1 : 1) : a.fullName().compareToIgnoreCase(b.fullName()));
        return out;
    }

    @Transactional
    public List<OperatorRow> setOperator(long staffId, boolean operator) {
        StaffUser u = staff.findById(staffId).orElseThrow(() -> ResourceNotFoundException.of("İşçi", staffId));
        if (u.getRole() == StaffRole.EDITOR) throw new ApiException(HttpStatus.BAD_REQUEST, "Redaktor operator ola bilməz");
        if (operator && !operators.existsById(staffId)) {
            SupportOperator op = new SupportOperator();
            op.setStaffId(staffId);
            operators.save(op);
        } else if (!operator) {
            operators.findById(staffId).ifPresent(operators::delete);
        }
        operators.flush();
        LiveFeed.record(LiveChange.of("SUPPORT", null, null, null, "UPDATED"));
        return operators();
    }

    // ================================================================== avtomatik işlər (SupportScheduler)

    /** Növbədəkiləri boş operatorlara paylayır. */
    @Transactional
    public int routeWaiting() {
        return route(tickets.lockWaiting());
    }

    /** Operator vaxtında cavab yazmadı: fasiləyə keçir, müraciət növbəyə qayıdır. */
    @Transactional
    public int releaseSilent() {
        Instant limit = Instant.now().minus(replyTimeout);
        int n = 0;
        for (SupportTicket t : tickets.findActive()) {
            if (t.getAssignedAt() == null || t.getAssignedAt().isAfter(limit)) continue;
            if (messages.countStaffSince(t.getId(), t.getAssignedStaffId(), t.getAssignedAt()) > 0) continue;
            SupportTicket locked = tickets.findForUpdate(t.getId()).orElse(null);
            if (locked == null || !SupportTicket.ACTIVE.equals(locked.getStatus())) continue;
            Long staffId = locked.getAssignedStaffId();
            operators.findForUpdate(staffId).ifPresent(op -> op.setAvailable(false));
            locked.setStatus(SupportTicket.WAITING);
            locked.setAssignedStaffId(null);
            locked.setAssignedAt(null);
            add(locked, SupportMessage.SYSTEM, null, null, "Operator hazırda cavab verə bilmir. Sizi başqa operatora yönləndiririk.");
            changed(locked);
            n++;
        }
        if (n > 0) route(tickets.lockWaiting());
        return n;
    }

    /** Operator son yazıb, müştəri uzun müddət susur: söhbət bağlanır. */
    @Transactional
    public int closeIdle() {
        Instant limit = Instant.now().minus(idleClose);
        int n = 0;
        for (SupportTicket t : tickets.findActive()) {
            if (!t.isAutoClose()) continue;
            if (t.getCustomerActiveAt() != null && t.getCustomerActiveAt().isAfter(limit)) continue;
            SupportMessage last = messages.findFirstByTicketIdOrderByIdDesc(t.getId()).orElse(null);
            if (last == null || !SupportMessage.STAFF.equals(last.getSender()) || last.getCreatedAt().isAfter(limit)) continue;
            SupportTicket locked = tickets.findForUpdate(t.getId()).orElse(null);
            if (locked == null || !SupportTicket.ACTIVE.equals(locked.getStatus())) continue;
            close(locked, "SYSTEM", null, null, "Cavab gəlmədiyi üçün söhbət avtomatik bağlandı. Yenə sualınız olsa, köməkçiyə yazın.");
            n++;
        }
        return n;
    }

    // ================================================================== daxili

    /** Verilən (kilidlənmiş) növbə müraciətlərini boş operatorlara verir. */
    private int route(List<SupportTicket> waiting) {
        int n = 0;
        for (SupportTicket t : waiting) {
            if (!SupportTicket.WAITING.equals(t.getStatus())) continue;
            List<Long> free = freeOperators();
            if (free.isEmpty()) break;
            Long pick = free.get(RANDOM.nextInt(free.size()));
            SupportOperator op = operators.findForUpdate(pick).orElse(null);
            if (op == null || !op.isAvailable() || tickets.findActiveByStaff(pick).isPresent()) continue;
            StaffUser u = staff.findById(pick).orElse(null);
            if (u == null) continue;
            assign(t, u);
            changed(t);
            n++;
        }
        return n;
    }

    private List<Long> freeOperators() {
        return jdbc.queryForList("""
                SELECT o.staff_id FROM support_operator o JOIN staff_user u ON u.id = o.staff_id AND u.active
                WHERE o.available AND o.last_seen_at > now() - make_interval(secs => ?)
                  AND NOT EXISTS (SELECT 1 FROM support_ticket t WHERE t.assigned_staff_id = o.staff_id AND t.status = 'ACTIVE')""",
                Long.class, (double) onlineWindow.toSeconds());
    }

    private void assign(SupportTicket t, StaffUser u) {
        t.setStatus(SupportTicket.ACTIVE);
        t.setAssignedStaffId(u.getId());
        t.setAssignedAt(Instant.now());
        tickets.saveAndFlush(t);
        add(t, SupportMessage.SYSTEM, null, null, "Operator " + u.getFullName() + " söhbətə qoşuldu.");
    }

    private void close(SupportTicket t, String by, String byName, String resolution, String note) {
        t.setStatus(SupportTicket.CLOSED);
        t.setClosedAt(Instant.now());
        t.setClosedBy(by);
        t.setCloserName(byName);
        t.setResolution(resolution);
        tickets.saveAndFlush(t);
        add(t, SupportMessage.SYSTEM, null, null, note);
        // Qiymət müraciəti: operator özü qiyməti dəyişməyibsə, yazışmadakı razılaşmanı yoxla
        if ("PRICE".equals(t.getTopic()) && t.getOrderId() != null && t.getPriceCheck() == null) {
            t.setPriceCheck("PENDING");
            async.checkPriceLater(t.getId());
        }
        if ("MANUAL".equals(t.getPriceCheck())) t.setPriceCheck(null);
        changed(t);
        route(tickets.lockWaiting());   // operator boşaldı
    }

    private SupportMessage add(SupportTicket t, String sender, String senderName, Long staffId, String body) {
        SupportMessage m = new SupportMessage();
        m.setTicketId(t.getId());
        m.setSender(sender);
        m.setSenderName(senderName);
        m.setStaffId(staffId);
        m.setBody(body);
        return messages.saveAndFlush(m);
    }

    private SupportMessage voice(SupportTicket t, String sender, String name, Long staffId, MultipartFile audio, String owner) {
        if (audio == null || audio.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "Səs faylı boşdur");
        if (audio.getSize() > MediaKind.VOICE.maxBytes()) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Səs çox uzundur");
        byte[] bytes;
        try {
            bytes = audio.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Səs faylı oxunmadı");
        }
        MediaFile mf = media.save(MediaKind.VOICE, bytes, owner);
        VoiceAnalysis va = VoiceAnalysis.of(bytes);
        SupportMessage m = add(t, sender, name, staffId, null);
        m.setMediaId(mf.getId());
        m.setMediaKind(MediaKind.VOICE.name());
        m.setVoiceSeconds(va == null ? null : va.seconds());
        m.setVoicePeaks(va == null ? null : va.peaks());
        m.setTranscriptStatus(async.speechEnabled() ? "PENDING" : "OFF");
        return m;
    }

    /** Müştəri söhbətdə deyilsə və bu, oxumadığı ilk operator mesajıdırsa — bildiriş (push). */
    private void notifyCustomer(SupportTicket t, SupportMessage m, String text) {
        boolean active = t.getCustomerActiveAt() != null && t.getCustomerActiveAt().isAfter(Instant.now().minusSeconds(30));
        if (active) return;
        long unseenBefore = messages.countFrom(t.getId(), SupportMessage.STAFF, t.getCustomerSeenId()) - 1;
        if (unseenBefore > 0) return;
        String body = text == null ? "" : text.length() > 140 ? text.substring(0, 140) + "…" : text;
        notifications.customerAlert(t.getCustomerId(), t.getOrderId(), "SUPPORT", "Operator cavab verdi", body);
    }

    private ResponseEntity<Resource> serve(long ticketId, long mediaId, MediaKind kind) {
        messages.findFirstByTicketIdAndMediaIdAndMediaKind(ticketId, mediaId, kind.name())
                .orElseThrow(() -> ResourceNotFoundException.of("Fayl", mediaId));
        return media.serve(mediaId);
    }

    private CustomerTicket customerView(SupportTicket t) {
        String orderNo = t.getOrderId() == null ? null : orders.findById(t.getOrderId()).map(Order::getOrderNo).orElse(null);
        boolean waiting = SupportTicket.WAITING.equals(t.getStatus());
        Integer position = waiting ? (int) tickets.countWaitingBefore(t.getCreatedAt(), t.getId()) + 1 : null;
        boolean online = !freeOrBusyOnline().isEmpty();
        return new CustomerTicket(t.getId(), t.getStatus(), t.getTopic(), t.getStage(), t.getOrderId(), orderNo, t.getSummary(),
                t.getAssignedStaffId() == null ? null : name(t.getAssignedStaffId()), position, online, messageDtos(t.getId()),
                t.getCreatedAt(), t.getClosedAt(), t.getResolution());
    }

    private List<Long> freeOrBusyOnline() {
        return jdbc.queryForList("""
                SELECT o.staff_id FROM support_operator o JOIN staff_user u ON u.id = o.staff_id AND u.active
                WHERE o.available AND o.last_seen_at > now() - make_interval(secs => ?)""",
                Long.class, (double) onlineWindow.toSeconds());
    }

    private StaffTicket staffView(StaffUser me, SupportTicket t) {
        Customer c = customers.findById(t.getCustomerId()).orElse(null);
        Order o = t.getOrderId() == null ? null : orders.findById(t.getOrderId()).orElse(null);
        boolean mine = me.getId().equals(t.getAssignedStaffId());
        List<Previous> previous = t.getOrderId() == null ? List.of() : tickets.findClosedForOrder(t.getOrderId(), t.getId()).stream()
                .limit(20)
                .map(p -> new Previous(p.getId(), p.getTopic(), p.getStage(), p.getClosedAt(),
                        p.getAssignedStaffId() == null ? null : name(p.getAssignedStaffId()), p.getResolution()))
                .toList();
        long unread = mine ? messages.countFrom(t.getId(), SupportMessage.CUSTOMER, t.getStaffSeenId()) : 0;
        return new StaffTicket(t.getId(), t.getStatus(), t.getTopic(), t.getStage(), t.getSummary(), t.getCustomerId(),
                c == null ? null : c.getName(), c == null ? null : c.getPhone(), t.getOrderId(), o == null ? null : o.getOrderNo(),
                o == null ? null : o.getStatus().name(), o == null ? null : o.getPickupAddress(), o == null ? null : o.getDestAddress(),
                o == null || o.getCargoType() == null ? null : o.getCargoType().name(), o == null ? null : o.getTons(),
                o == null ? null : o.getPrice(), o == null ? "AZN" : o.getCurrency(), mine,
                t.getAssignedStaffId() == null ? null : name(t.getAssignedStaffId()), t.isAutoClose(), unread, messageDtos(t.getId()),
                previous, t.getCreatedAt(), t.getClosedAt(), t.getClosedBy(), t.getResolution(), priceCheck(t));
    }

    private static PriceCheck priceCheck(SupportTicket t) {
        String s = t.getPriceCheck();
        if (s == null || "MANUAL".equals(s)) return null;
        return new PriceCheck(s, t.getPriceBefore(), t.getPriceAfter(), t.getPriceNote());
    }

    private List<MessageDto> messageDtos(long ticketId) {
        Map<Long, Long> sizes = new java.util.HashMap<>();
        List<SupportMessage> list = messages.findByTicketIdOrderByIdAsc(ticketId);
        for (SupportMessage m : list) {
            if (MediaKind.VIDEO.name().equals(m.getMediaKind()) && m.getMediaId() != null) {
                sizes.put(m.getMediaId(), media.get(m.getMediaId()).getSizeBytes());
            }
        }
        return list.stream().map(m -> {
            String k = m.getMediaKind();
            Long mid = m.getMediaId();
            VoiceDto v = MediaKind.VOICE.name().equals(k) && mid != null
                    ? new VoiceDto(mid, m.getVoiceSeconds(), m.getVoicePeaks(), m.getTranscript(), m.getTranscriptStatus()) : null;
            return new MessageDto(m.getId(), m.getSender(), m.getSenderName(), m.getBody(),
                    MediaKind.IMAGE.name().equals(k) ? mid : null, MediaKind.VIDEO.name().equals(k) ? mid : null,
                    MediaKind.VIDEO.name().equals(k) ? sizes.get(mid) : null, v, m.getCreatedAt());
        }).toList();
    }

    private Long activeId(StaffUser me) {
        return tickets.findActiveByStaff(me.getId()).map(SupportTicket::getId).orElse(null);
    }

    private String name(Long staffId) {
        return staff.findById(staffId).map(StaffUser::getFullName).orElse(null);
    }

    private SupportTicket ticket(long id) {
        return tickets.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Müraciət", id));
    }

    private SupportTicket mine(Customer c, long id) {
        SupportTicket t = ticket(id);
        if (!c.getId().equals(t.getCustomerId())) throw ResourceNotFoundException.of("Müraciət", id);
        return t;
    }

    private SupportTicket mineForUpdate(Customer c, long id) {
        SupportTicket t = tickets.findForUpdate(id).orElseThrow(() -> ResourceNotFoundException.of("Müraciət", id));
        if (!c.getId().equals(t.getCustomerId())) throw ResourceNotFoundException.of("Müraciət", id);
        return t;
    }

    private SupportTicket writable(Customer c, long id) {
        SupportTicket t = mine(c, id);
        if (!t.open()) throw new ApiException(HttpStatus.CONFLICT, "Müraciət bağlanıb. Yeni sualınızı köməkçiyə yazın");
        return t;
    }

    private SupportTicket myActive(StaffUser me, long id) {
        SupportTicket t = ticket(id);
        if (!SupportTicket.ACTIVE.equals(t.getStatus()) || !me.getId().equals(t.getAssignedStaffId())) {
            throw new ApiException(HttpStatus.CONFLICT, t.open() ? "Əvvəlcə müraciəti öz üzərinizə götürün" : "Müraciət bağlanıb");
        }
        return t;
    }

    private static void changed(SupportTicket t) {
        // orderId göndərilmir: sürücülərə getməsin. Müştəri customerId ilə tapılır.
        LiveFeed.record(new LiveChange("SUPPORT", t.getId(), null, null, t.getCustomerId(), null, "UPDATED"));
    }

    private static String requireText(String text) {
        String t = cut(text, 2000);
        if (t == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Mesaj boşdur");
        return t;
    }

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String money(Double v) {
        if (v == null) return "—";
        return v == Math.rint(v) ? String.valueOf(v.longValue()) : String.format(java.util.Locale.ROOT, "%.2f", v);
    }
}
