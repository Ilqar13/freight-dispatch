package az.freight.notification;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import az.freight.entity.Assignment;
import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.Order;
import az.freight.enums.AssignmentKind;
import az.freight.enums.OrderEventType;
import az.freight.event.OrderEventLoggedEvent;
import az.freight.notification.push.PushService;
import az.freight.repository.AssignmentRepository;
import az.freight.repository.CustomerRepository;
import az.freight.repository.DriverRepository;
import az.freight.repository.OrderRepository;
import java.util.EnumSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sifariş hadisəsini kimə və necə çatdırmaq lazım olduğunu həll edir:
 * bazaya yazır (zəng ikonu), canlı kanala göndərir (SSE), telefona push (Firebase) və müştəriyə e-poçt atır.
 *
 * <pre>
 *  Dispetçerlər: yeni sifariş, qəbul, imtina, nasazlıq, əvəzedici, ləğv, çatdırılma
 *  Müştəri:      maşın təyin olundu, yola çıxdı, nasazlıq, əvəzedici, yük götürüldü, çatdırıldı, ləğv, ötürüldü
 *  Sürücü:       ona təyinat, ona ötürmə, əvəzedici kimi çağırış, sifarişi ləğv olundu
 * </pre>
 * Commit-dən sonra və ayrıca axında işləyir: bildiriş xətası sifarişin özünü pozmur, cavabı ləngitmir.
 */
@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private static final Set<OrderEventType> FOR_STAFF = EnumSet.of(OrderEventType.CREATED, OrderEventType.ACCEPTED,
            OrderEventType.RELEASED, OrderEventType.BREAKDOWN, OrderEventType.REPLACEMENT_ASSIGNED,
            OrderEventType.CANCELLED, OrderEventType.DELIVERED);
    private static final Set<OrderEventType> FOR_CUSTOMER = EnumSet.of(OrderEventType.ASSIGNED, OrderEventType.ACCEPTED,
            OrderEventType.STARTED, OrderEventType.BREAKDOWN, OrderEventType.REPLACEMENT_ASSIGNED,
            OrderEventType.CARGO_PICKED_UP, OrderEventType.DELIVERED, OrderEventType.CANCELLED, OrderEventType.TRANSFERRED);
    /** Müştəriyə e-poçt yalnız əsas mərhələlərdə (hər hadisəyə yox). */
    private static final Set<OrderEventType> MAIL_CUSTOMER = EnumSet.of(OrderEventType.ASSIGNED, OrderEventType.ACCEPTED,
            OrderEventType.STARTED, OrderEventType.BREAKDOWN, OrderEventType.REPLACEMENT_ASSIGNED,
            OrderEventType.DELIVERED, OrderEventType.CANCELLED);
    private static final Set<OrderEventType> FOR_DRIVER = EnumSet.of(OrderEventType.ASSIGNED,
            OrderEventType.TRANSFERRED, OrderEventType.REPLACEMENT_ASSIGNED, OrderEventType.CANCELLED);

    /** Avtopilotun tarixçədəki adı (autopilot paketi ilə eyni). */
    public static final String AUTOPILOT = "AVTOPILOT";

    private final NotificationStore store;
    private final NotificationHub hub;
    private final MailNotifier mail;
    private final PushService push;
    private final OrderRepository orders;
    private final CustomerRepository customers;
    private final DriverRepository drivers;
    private final AssignmentRepository assignments;

    @Value("${notifications.keep-days:90}")
    private int keepDays;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderEvent(OrderEventLoggedEvent e) {
        try {
            route(e);
        } catch (RuntimeException ex) {
            log.warn("Bildiriş yaradılmadı (sifariş #{}, {}): {}", e.orderId(), e.type(), ex.getMessage());
        }
    }

    void route(OrderEventLoggedEvent e) {
        Order order = orders.findById(e.orderId()).orElse(null);
        if (order == null) return;
        String ref = order.getOrderNo() != null ? order.getOrderNo() : "#" + order.getId();
        String title = title(e.type()) + " · " + ref;

        // Avtopilotun öz "geri aldı → növbəti maşına verdi" addımları dispetçeri bezdirməsin (nəticə ayrıca bildirilir)
        boolean autopilotStep = AUTOPILOT.equals(e.actor()) && e.type() == OrderEventType.RELEASED;
        if (FOR_STAFF.contains(e.type()) && !autopilotStep) {
            String body = e.type() == OrderEventType.CREATED
                    ? order.getCustomerName() + (order.getDestAddress() != null ? " → " + order.getDestAddress() : "")
                    : e.message();
            deliver(RecipientType.STAFF, null, order.getId(), e, title, body);
        }

        if (FOR_CUSTOMER.contains(e.type()) && order.getCustomerId() != null) {
            String body = customerText(e);
            deliver(RecipientType.CUSTOMER, order.getCustomerId(), order.getId(), e, title, body);
            if (MAIL_CUSTOMER.contains(e.type()) && mail.enabled()) {
                Customer c = customers.findById(order.getCustomerId()).orElse(null);
                if (c != null) {
                    mail.send(c.getEmail(), "[Freight] " + title,
                            "Salam, " + c.getName() + ".\n\n" + body + "\n\nSifarişin gedişatını kabinetinizdə izləyə bilərsiniz.");
                }
            }
        }

        if (FOR_DRIVER.contains(e.type())) {
            Driver d = targetDriver(order.getId(), e.type());
            // Hadisəni sürücü özü edibsə (məs. özü imtina etdi), ona bildiriş getmir
            if (d != null && (e.actor() == null || !e.actor().equals(d.getFullName()))) {
                deliver(RecipientType.DRIVER, d.getId(), order.getId(), e, title, driverText(e, order));
            }
        }
    }

    /** Sifariş hadisəsi olmayan xəbərdarlıq dispetçerlərə (məs. avtopilot: "maşın tapılmır, 1 saata yüklənməlidir"). */
    public void staffAlert(Long orderId, String kind, String title, String body) {
        try {
            NotificationDto n = store.insert(RecipientType.STAFF, null, orderId, kind, title, body);
            hub.publish(RecipientType.STAFF, null, n);
            push.notify(RecipientType.STAFF, null, n);
        } catch (RuntimeException ex) {
            log.warn("Dispetçer xəbərdarlığı göndərilmədi (sifariş #{}): {}", orderId, ex.getMessage());
        }
    }

    /** Sifariş hadisəsi olmayan xəbər müştəriyə (məs. canlı dəstəkdə operator cavab yazdı). */
    public void customerAlert(long customerId, Long orderId, String kind, String title, String body) {
        try {
            NotificationDto n = store.insert(RecipientType.CUSTOMER, customerId, orderId, kind, title, body);
            hub.publish(RecipientType.CUSTOMER, customerId, n);
            push.notify(RecipientType.CUSTOMER, customerId, n);
        } catch (RuntimeException ex) {
            log.warn("Müştəri bildirişi göndərilmədi (müştəri #{}): {}", customerId, ex.getMessage());
        }
    }

    private void deliver(RecipientType type, Long recipientId, Long orderId, OrderEventLoggedEvent e, String title, String body) {
        NotificationDto n = store.insert(type, recipientId, orderId, e.type().name(), title, body);
        hub.publish(type, recipientId, n);   // tətbiq açıqdırsa: dərhal ekranda
        push.notify(type, recipientId, n);   // telefon kilidli / tətbiq bağlıdırsa: Firebase push
    }

    /** Təyinat/ötürmə/ləğvdə: sifarişin son əsas maşınının sürücüsü; əvəzedicidə: əvəzedici maşının sürücüsü. */
    private Driver targetDriver(Long orderId, OrderEventType type) {
        Assignment a = assignments.findTopByOrderIdOrderByIdDesc(orderId).orElse(null);
        if (a == null) return null;
        if (type == OrderEventType.REPLACEMENT_ASSIGNED && a.getKind() != AssignmentKind.REPLACEMENT) return null;
        return drivers.findFirstByTruckIdAndActiveTrue(a.getTruckId()).orElse(null);
    }

    static String title(OrderEventType t) {
        return switch (t) {
            case CREATED -> "Yeni sifariş";
            case ACCEPTED -> "Sürücü sifarişi qəbul etdi";
            case ASSIGNED -> "Maşın təyin olundu";
            case STARTED -> "Yük yola çıxdı";
            case DELIVERED -> "Çatdırıldı";
            case CANCELLED -> "Sifariş ləğv edildi";
            case RELEASED -> "Yük hovuza qaytarıldı";
            case TRANSFERRED -> "Reys başqa maşına ötürüldü";
            case BREAKDOWN -> "Yolda nasazlıq";
            case REPLACEMENT_SEARCH -> "Əvəzedici maşın axtarılır";
            case REPLACEMENT_ASSIGNED -> "Əvəzedici maşın yoldadır";
            case CARGO_PICKED_UP -> "Yük əvəzedici maşına keçdi";
            case NOTE -> "Qeyd";
        };
    }

    private static String customerText(OrderEventLoggedEvent e) {
        return switch (e.type()) {
            case BREAKDOWN -> "Maşın yolda texniki səbəbdən dayandı. Ən yaxın boş maşın avtomatik çağırılır, yükünüz davam edəcək.";
            case DELIVERED -> "Yükünüz çatdırıldı. Bizi seçdiyiniz üçün təşəkkür edirik.";
            default -> e.message();
        };
    }

    private static String driverText(OrderEventLoggedEvent e, Order order) {
        String where = order.getDestAddress() != null ? " Təyinat: " + order.getDestAddress() + "." : "";
        return switch (e.type()) {
            case ASSIGNED -> "Sizə yeni reys təyin olundu." + where;
            case REPLACEMENT_ASSIGNED -> "Nasazlıq yerinə əvəzedici kimi çağırıldınız. Yükü götürüb çatdırın." + where;
            case CANCELLED -> "Bu sifariş ləğv olundu, reysə çıxmayın.";
            default -> e.message();
        };
    }

    @SchedulerLock(name = "notifications-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Scheduled(cron = "0 30 3 * * *")
    public void purge() {
        int n = store.purgeOlderThanDays(keepDays);
        if (n > 0) log.info("{} köhnə bildiriş silindi", n);
    }
}
