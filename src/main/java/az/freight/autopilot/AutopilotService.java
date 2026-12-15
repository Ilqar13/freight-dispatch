package az.freight.autopilot;

import az.freight.dto.AssignmentDto;
import az.freight.dto.Candidate;
import az.freight.dto.OrderStatusUpdateDto;
import az.freight.entity.Assignment;
import az.freight.entity.Customer;
import az.freight.entity.Order;
import az.freight.entity.Truck;
import az.freight.enums.CustomerStatus;
import az.freight.enums.OrderEventType;
import az.freight.enums.OrderStatus;
import az.freight.notification.NotificationService;
import az.freight.repository.AssignmentRepository;
import az.freight.repository.CustomerRepository;
import az.freight.repository.OrderRepository;
import az.freight.repository.TruckRepository;
import az.freight.service.DispatchService;
import az.freight.service.OrderEventService;
import az.freight.service.OrderService;
import az.freight.util.GeoUtils;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Avtopilotun qərar məntiqi. Hər sifariş öz tranzaksiyasında emal olunur (birinin xətası digərini pozmur).
 * Maşın seçimi dispetçerin "Avtomatik təyin et" düyməsi ilə eyni alqoritmdir (DispatchService) —
 * avtopilot üstündən təhlükəsizlik şərtləri, sürücü təsdiqi və təkrar cəhdlər əlavə edir.
 */
@Service
public class AutopilotService {

    /** Tarixçədə "kim etdi". */
    public static final String ACTOR = NotificationService.AUTOPILOT;
    /** Dispetçerə "maşın tapılmır" xəbərdarlığı yükləməyə bu qədər qalmış. */
    static final Duration WARN_BEFORE = Duration.ofHours(1);

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("dd.MM HH:mm", Locale.ROOT);

    private final AutopilotStore store;
    private final DispatchService dispatch;
    private final OrderService orderService;
    private final OrderRepository orders;
    private final TruckRepository trucks;
    private final CustomerRepository customers;
    private final AssignmentRepository assignments;
    private final OrderEventService eventLog;
    private final NotificationService notifications;
    private final ZoneId zone;

    public AutopilotService(AutopilotStore store, DispatchService dispatch, OrderService orderService,
                            OrderRepository orders, TruckRepository trucks, CustomerRepository customers,
                            AssignmentRepository assignments, OrderEventService eventLog,
                            NotificationService notifications, @Value("${autopilot.zone:Asia/Baku}") String zone) {
        this.store = store;
        this.dispatch = dispatch;
        this.orderService = orderService;
        this.orders = orders;
        this.trucks = trucks;
        this.customers = customers;
        this.assignments = assignments;
        this.eventLog = eventLog;
        this.notifications = notifications;
        this.zone = ZoneId.of(zone);
    }

    public ZoneId zone() {
        return zone;
    }

    // ================================================================== bir sifariş

    /** Gözləyən sifariş üçün qərar: təyin et / tövsiyə et / niyə olmadığını yaz. */
    @Transactional
    public void process(long orderId, AutopilotSettings s, Instant now) {
        if (s.mode() == AutopilotMode.OFF) return;
        Order order = orders.findById(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.CREATED || order.isManualOnly()) return;
        // Yandırılanda "yalnız yeni sifarişlər" seçilibsə, köhnələrə toxunmuruq (artıq baxdıqlarımız istisna)
        if (s.activeSince() != null && order.getCreatedAt().isBefore(s.activeSince()) && !store.touched(orderId)) return;

        String overdue = timeAlerts(order, now);

        String wait = waitReason(order, s, now);
        if (wait != null) {
            store.note(orderId, prefix(overdue) + "🤖 " + wait);
            return;
        }
        String skip = skipReason(order, s);
        if (skip != null) {
            skipped(order, skip, overdue);
            return;
        }
        if (store.attempts(orderId) >= s.maxAttempts()) {
            handBack(order, s.maxAttempts() + " sürücü təyinatı vaxtında qəbul etmədi və ya imtina etdi", overdue);
            return;
        }

        List<Candidate> ranked = dispatch.preview(orderId);
        if (ranked.isEmpty()) {
            skipped(order, "Uyğun maşın yoxdur: tip, tutum, sənədlər, sürücü və ya GPS uyğun gəlmir", overdue);
            return;
        }
        Set<Long> tried = new HashSet<>(store.triedTrucks(orderId));
        List<Candidate> ok = new ArrayList<>();
        List<Double> okKm = new ArrayList<>();
        double nearestKm = Double.MAX_VALUE;
        for (Candidate c : ranked) {
            if (tried.contains(c.getTruckId())) continue;
            Optional<Truck> t = trucks.findById(c.getTruckId());
            if (t.isEmpty()) continue;
            double km = GeoUtils.haversineKm(t.get().getLat(), t.get().getLon(), order.loadLat(), order.loadLon());
            nearestKm = Math.min(nearestKm, km);
            if (km > s.maxPickupKm()) continue;
            ok.add(c);
            okKm.add(km);
        }
        if (ok.isEmpty()) {
            String why = nearestKm == Double.MAX_VALUE
                    ? "Uyğun maşınların hamısı bu sifariş üçün artıq sınanıb"
                    : String.format(Locale.ROOT, "Yaxında boş maşın yoxdur: ən yaxın uyğun maşın %.0f km-dədir (limit %.0f km)",
                            nearestKm, s.maxPickupKm());
            skipped(order, why, overdue);
            return;
        }

        Candidate best = ok.get(0);
        String summary = String.format(Locale.ROOT, "%s · yükləməyə %.0f km · reys %.0f km, ~%.1f saat",
                best.getPlate(), okKm.get(0), best.getDistanceKm(), best.getEtaHours());
        String alternatives = alternatives(ok, okKm);

        if (s.mode() == AutopilotMode.SUGGEST) {
            Optional<AutopilotStore.Decision> last = store.last(orderId);
            boolean same = last.isPresent() && "SUGGESTED".equals(last.get().action())
                    && Objects.equals(last.get().truckId(), best.getTruckId());
            if (!same) {
                store.decide(orderId, "SUGGESTED", best.getTruckId(), best.getScore(), "Tövsiyə: " + summary + alternatives);
            }
            store.note(orderId, prefix(overdue) + "🤖 Tövsiyə: " + summary);
            return;
        }

        // AUTO: təyin et və sürücüdən təsdiq gözlə
        AssignmentDto a = dispatch.assignCandidate(orderId, best, ACTOR);   // yenidən sıralamadan
        store.setDeadline(a.getId(), now.plus(Duration.ofMinutes(s.confirmMinutes())));
        store.decide(orderId, "ASSIGNED", best.getTruckId(), best.getScore(), summary + alternatives);
        store.note(orderId, null);
        eventLog.log(orderId, OrderEventType.NOTE,
                "🤖 Avtopilot seçdi: " + summary + ". Sürücü " + s.confirmMinutes() + " dəq ərzində qəbul etməlidir." + alternatives,
                ACTOR);
    }

    /** Sürücü vaxtında təsdiqləmədi: təyinatı geri al (sifariş hovuza, maşın boşalır). Növbəti maşını runner seçir. */
    @Transactional
    public boolean expire(AutopilotStore.Expired e, AutopilotSettings s) {
        if (!store.lockExpired(e.assignmentId())) return false;   // bu arada təsdiqlənib
        Order order = orders.findById(e.orderId()).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.TRUCK_ASSIGNED) return false;
        Assignment latest = assignments.findTopByOrderIdOrderByIdDesc(e.orderId()).orElse(null);
        if (latest == null || latest.getId() != e.assignmentId()) return false;

        String plate = trucks.findById(e.truckId()).map(Truck::getPlate).orElse("#" + e.truckId());
        store.decide(e.orderId(), "TIMEOUT", e.truckId(), null,
                plate + ": sürücü " + s.confirmMinutes() + " dəq ərzində qəbul etmədi");
        OrderStatusUpdateDto back = new OrderStatusUpdateDto();
        back.setStatus(OrderStatus.CREATED);
        back.setReason("🤖 " + plate + " sürücüsü " + s.confirmMinutes() + " dəq ərzində qəbul etmədi, növbəti maşın axtarılır");
        orderService.updateStatus(e.orderId(), back, ACTOR);
        return true;
    }

    /**
     * Sifariş hovuza qayıtdı (RELEASED), avtopilot özü qaytarmayıb. Sürücü imtina edibsə — növbəti maşın;
     * dispetçer avtopilotun təyinatını geri alıbsa — bu sifarişə daha toxunmuruq ("əl ilə idarə").
     * @return true = avtopilot sifarişi emal etməyə davam etsin
     */
    @Transactional
    public boolean onReleased(long orderId) {
        Optional<AutopilotStore.Decision> last = store.last(orderId);
        boolean recentlyDeclined = last.isPresent() && "DECLINED".equals(last.get().action())
                && last.get().createdAt().isAfter(Instant.now().minus(Duration.ofMinutes(5)));
        if (recentlyDeclined) return true;

        Assignment latest = assignments.findTopByOrderIdOrderByIdDesc(orderId).orElse(null);
        if (latest != null && ACTOR.equals(latest.getAssignedBy())) {
            store.manualOnly(orderId, true);
            store.decide(orderId, "HANDED_BACK", latest.getTruckId(), null,
                    "Dispetçer avtopilotun təyinatını geri aldı: sifariş əl ilə idarəyə keçdi");
            store.note(orderId, "✋ Əl ilə idarə: dispetçer avtopilotun təyinatını geri aldı");
            return false;
        }
        return true;
    }

    /** Sürücü avtopilotun verdiyi reysdən imtina etdi (DriverPortalService.release çağırır, status dəyişməzdən əvvəl). */
    @Transactional
    public void driverDeclined(Assignment latest, String reason) {
        if (latest == null || !ACTOR.equals(latest.getAssignedBy())) return;
        String plate = trucks.findById(latest.getTruckId()).map(Truck::getPlate).orElse("#" + latest.getTruckId());
        store.decide(latest.getOrderId(), "DECLINED", latest.getTruckId(), null,
                plate + ": sürücü imtina etdi" + (reason == null || reason.isBlank() ? "" : " (" + reason.trim() + ")"));
    }

    // ================================================================== qaydalar

    /** Hələ tez: avtopilot sonra yenə baxacaq (qərar yazılmır, yalnız qeyd). */
    String waitReason(Order order, AutopilotSettings s, Instant now) {
        LocalTime local = LocalTime.ofInstant(now, zone);
        if (!s.withinHours(local)) {
            return "İş saatlarından kənar (" + s.workFrom() + "–" + s.workTo() + "): avtopilot gözləyir";
        }
        if (order.getPickupFrom() != null && order.getPickupFrom().isAfter(now.plus(Duration.ofHours(s.leadHours())))) {
            Instant at = order.getPickupFrom().minus(Duration.ofHours(s.leadHours()));
            return "Yükləməyə hələ çox var: " + HM.format(at.atZone(zone)) + "-dən sonra təyin ediləcək";
        }
        return null;
    }

    /** Bu sifarişi avtopilot ümumiyyətlə təyin etməməlidir (qərar yazılır, dispetçer görür). */
    String skipReason(Order order, AutopilotSettings s) {
        if (s.skipHazardous() && order.isHazardous()) {
            return "Təhlükəli yük (ADR): yalnız dispetçer təyin edir";
        }
        if (order.getTons() > s.maxTons()) {
            return String.format(Locale.ROOT, "Ağır yük: %.1f t (avtopilot limiti %.1f t)", order.getTons(), s.maxTons());
        }
        if (order.isUrgent() && !s.urgentAuto()) {
            return "Təcili sifariş: ayarlara görə dispetçer təyin edir";
        }
        if (order.getCustomerId() != null) {
            Customer c = customers.findById(order.getCustomerId()).orElse(null);
            if (c == null || c.getStatus() != CustomerStatus.ACTIVE) {
                return "Müştəri aktiv deyil: dispetçer yoxlamalıdır";
            }
        }
        return null;
    }

    /** Yükləmə vaxtı yaxınlaşıb/keçib, maşın yoxdur: dispetçerə bir dəfə xəbər. Qaytarır: qeydə əlavə ("⏰ ..."), yoxdursa null. */
    private String timeAlerts(Order order, Instant now) {
        Instant from = order.getPickupFrom();
        if (from == null) return null;
        Instant end = order.getPickupTo() != null ? order.getPickupTo() : from;
        String ref = order.getOrderNo() != null ? order.getOrderNo() : "#" + order.getId();
        if (now.isAfter(end)) {
            if (!store.has(order.getId(), "OVERDUE")) {
                store.decide(order.getId(), "OVERDUE", null, null, "Yükləmə vaxtı keçib, maşın təyin olunmayıb");
                notifications.staffAlert(order.getId(), "AUTOPILOT", "⏰ Vaxtı keçib · " + ref,
                        "Yükləmə vaxtı (" + HM.format(end.atZone(zone)) + ") keçib, maşın təyin olunmayıb. Müştəri ilə əlaqə saxlayın.");
            }
            return "⏰ Vaxtı keçib";
        }
        if (now.isAfter(from.minus(WARN_BEFORE)) && !store.has(order.getId(), "WARNED")) {
            store.decide(order.getId(), "WARNED", null, null, "Yükləməyə 1 saatdan az qalıb, maşın yoxdur");
            notifications.staffAlert(order.getId(), "AUTOPILOT", "⚠️ Maşın tapılmır · " + ref,
                    "Yükləmə " + HM.format(from.atZone(zone)) + "-dədir, hələ maşın təyin olunmayıb.");
        }
        return null;
    }

    private void skipped(Order order, String reason, String overdue) {
        Optional<AutopilotStore.Decision> last = store.last(order.getId());
        boolean same = last.isPresent() && "SKIPPED".equals(last.get().action()) && reason.equals(last.get().reason());
        if (!same) {
            store.decide(order.getId(), "SKIPPED", null, null, reason);
        }
        store.note(order.getId(), prefix(overdue) + "🤖 " + reason);
    }

    private void handBack(Order order, String reason, String overdue) {
        Optional<AutopilotStore.Decision> last = store.last(order.getId());
        if (last.isEmpty() || !"HANDED_BACK".equals(last.get().action())) {
            store.decide(order.getId(), "HANDED_BACK", null, null, reason);
            String ref = order.getOrderNo() != null ? order.getOrderNo() : "#" + order.getId();
            notifications.staffAlert(order.getId(), "AUTOPILOT", "🤖 Dispetçerə qaytarıldı · " + ref, reason);
        }
        store.note(order.getId(), prefix(overdue) + "🤖 Dispetçerə qaytarıldı: " + reason);
    }

    private static String alternatives(List<Candidate> ok, List<Double> km) {
        if (ok.size() < 2) return "";
        StringBuilder sb = new StringBuilder(" Alternativlər: ");
        for (int i = 1; i < Math.min(ok.size(), 3); i++) {
            if (i > 1) sb.append(", ");
            sb.append(String.format(Locale.ROOT, "%s (%.0f km)", ok.get(i).getPlate(), km.get(i)));
        }
        return sb.append('.').toString();
    }

    private static String prefix(String overdue) {
        return overdue == null ? "" : overdue + " · ";
    }
}
