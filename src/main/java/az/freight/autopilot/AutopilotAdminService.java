package az.freight.autopilot;

import az.freight.enums.OrderEventType;
import az.freight.enums.StaffRole;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.entity.StaffUser;
import az.freight.notification.NotificationService;
import az.freight.repository.OrderRepository;
import az.freight.service.OrderEventService;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Ayarlar, statistika və dispetçerin "əl ilə idarə" düyməsi. */
@Service
@RequiredArgsConstructor
public class AutopilotAdminService {

    private static final int DAY = 24;

    private final AutopilotStore store;
    private final AutopilotService service;
    private final OrderRepository orders;
    private final OrderEventService eventLog;
    private final NotificationService notifications;
    private final AutopilotKick kick;

    public static boolean canEdit(StaffUser u) {
        return u.getRole() == StaffRole.SUPER_ADMIN || u.getRole() == StaffRole.ADMIN;
    }

    @Transactional(readOnly = true)
    public AutopilotDtos.Overview overview(StaffUser me) {
        return new AutopilotDtos.Overview(store.settings(), stats(), canEdit(me), service.zone().getId());
    }

    @Transactional(readOnly = true)
    public AutopilotDtos.Stats stats() {
        long[] sug = store.suggestionAcceptance(DAY);
        double[] resp = store.driverResponse(DAY);
        return new AutopilotDtos.Stats(store.counts(DAY), store.topSkipReasons(DAY, 5), sug[0], sug[1],
                (long) resp[0], (long) resp[1], (long) resp[2], resp[3], store.pendingOrders(1000).size());
    }

    @Transactional
    public AutopilotDtos.Overview update(AutopilotDtos.UpdateRequest req, StaffUser me, String actor) {
        if (!canEdit(me)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Avtopilotu yalnız admin dəyişə bilər");
        }
        AutopilotSettings old = store.settings();
        AutopilotSettings s = req.settings();
        // Yandırılma anı: "yalnız yeni sifarişlər" seçilibsə bu andan əvvəlkilərə toxunulmur
        Instant since = old.activeSince();
        boolean turningOn = old.mode() == AutopilotMode.OFF && s.mode() != AutopilotMode.OFF;
        if (turningOn) {
            since = req.includePending() ? null : Instant.now();
        }
        store.saveSettings(s, since, actor);

        if (old.mode() != s.mode()) {
            notifications.staffAlert(null, "AUTOPILOT", "🤖 Avtopilot: " + label(s.mode()),
                    me.getFullName() + " rejimi dəyişdi: " + label(old.mode()) + " → " + label(s.mode()));
        }
        if (s.mode() != AutopilotMode.OFF) {
            kick.later();   // commit-dən sonra gözləyənlərə dərhal bax
        }
        return overview(me);
    }

    public List<AutopilotStore.Decision> decisions(Long orderId, int limit) {
        return orderId != null ? store.forOrder(orderId) : store.recent(Math.min(Math.max(limit, 1), 200));
    }

    /** Dispetçer: avtopilot bu sifarişə toxunmasın (və ya yenidən toxunsun). */
    @Transactional
    public void manual(long orderId, boolean manualOnly, String actor) {
        if (!orders.existsById(orderId)) throw ResourceNotFoundException.of("Sifariş", orderId);
        store.manualOnly(orderId, manualOnly);
        store.note(orderId, manualOnly ? "✋ Əl ilə idarə: avtopilot bu sifarişə toxunmur" : null);
        eventLog.log(orderId, OrderEventType.NOTE,
                manualOnly ? "Sifariş əl ilə idarəyə keçirildi: avtopilot toxunmayacaq" : "Avtopilot bu sifariş üçün yenidən aktivdir",
                actor);
        if (!manualOnly) kick.later();
    }

    static String label(AutopilotMode m) {
        return switch (m) {
            case OFF -> "söndürülüb";
            case SUGGEST -> "təklif";
            case AUTO -> "avtomatik";
        };
    }
}
