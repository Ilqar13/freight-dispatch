package az.freight.audit;

import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.SiteContent;
import az.freight.entity.StaffUser;
import az.freight.entity.Truck;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;
import java.time.temporal.TemporalAccessor;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Hibernate hadisələri: izlənən varlıq yaradılanda, dəyişəndə və silinəndə audit jurnalına yazır. Hər servisə əl ilə
 * çağırış əlavə etmək lazım deyil — yeni redaktə yolu da avtomatik jurnala düşür.
 *
 * <ul>
 *   <li>Yazılmır: GPS (lat/lon), versiya, giriş sayğacları, yaradılma vaxtı — səs-küydür.</li>
 *   <li>Gizlənir: parol, PİN, 2FA açarları — yalnız "dəyişdi" görünür.</li>
 *   <li>Bazada toplu UPDATE (giriş sayğacı) Hibernate hadisəsi yaratmır — jurnala düşmür.</li>
 * </ul>
 */
@Component
public class AuditEntityListener implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener {

    private static final Map<Class<?>, String> TRACKED = Map.of(
            Truck.class, "TRUCK",
            Driver.class, "DRIVER",
            Customer.class, "CUSTOMER",
            StaffUser.class, "STAFF_USER",
            SiteContent.class, "SITE");

    static final Set<String> IGNORED = Set.of("version", "failedAttempts", "lockedUntil", "lat", "lon",
            "positionUpdatedAt", "createdAt", "updatedAt", "totpLastStep", "geom");
    static final Set<String> SECRET = Set.of("passwordHash", "pinHash", "totpSecret", "totpPendingSecret");
    static final String HIDDEN = "***";

    private final EntityManagerFactory emf;
    private final ObjectProvider<AuditLog> audit;

    public AuditEntityListener(EntityManagerFactory emf, ObjectProvider<AuditLog> audit) {
        this.emf = emf;
        this.audit = audit;
    }

    @PostConstruct
    void register() {
        EventListenerRegistry registry = emf.unwrap(SessionFactoryImplementor.class)
                .getServiceRegistry().getService(EventListenerRegistry.class);
        registry.appendListeners(EventType.POST_INSERT, this);
        registry.appendListeners(EventType.POST_UPDATE, this);
        registry.appendListeners(EventType.POST_DELETE, this);
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        String type = TRACKED.get(event.getEntity().getClass());
        if (type == null) return;
        audit.getObject().record("CREATE", type, id(event.getId()), summary(event.getEntity()), null);
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        String type = TRACKED.get(event.getEntity().getClass());
        if (type == null) return;
        Map<String, Map<String, Object>> changes = diff(event.getPersister().getPropertyNames(),
                event.getOldState(), event.getState(), event.getDirtyProperties());
        if (changes.isEmpty()) return;   // yalnız GPS, sayğac və s. dəyişib
        audit.getObject().record("UPDATE", type, id(event.getId()), summary(event.getEntity()), changes);
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        String type = TRACKED.get(event.getEntity().getClass());
        if (type == null) return;
        audit.getObject().record("DELETE", type, id(event.getId()), summary(event.getEntity()), null);
    }

    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }

    /** Köhnə və yeni dəyərlər: {@code {"sahə": {"from": ..., "to": ...}}}. */
    static Map<String, Map<String, Object>> diff(String[] names, Object[] oldState, Object[] state, int[] dirty) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (state == null) return out;
        int[] indexes = dirty;
        if (indexes == null) {
            indexes = new int[names.length];
            for (int i = 0; i < names.length; i++) indexes[i] = i;
        }
        for (int i : indexes) {
            String name = names[i];
            if (IGNORED.contains(name)) continue;
            Object before = oldState == null ? null : oldState[i];
            Object after = state[i];
            if (oldState != null && Objects.equals(before, after)) continue;
            Map<String, Object> change = new LinkedHashMap<>();
            if (SECRET.contains(name)) {
                change.put("from", HIDDEN);
                change.put("to", HIDDEN + " (dəyişdi)");
            } else {
                change.put("from", oldState == null ? "?" : format(before));
                change.put("to", format(after));
            }
            out.put(name, change);
        }
        return out;
    }

    static Object format(Object v) {
        if (v == null || v instanceof Number || v instanceof Boolean) return v;
        if (v instanceof Enum<?> e) return e.name();
        String s = v instanceof TemporalAccessor ? v.toString() : String.valueOf(v);
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    static String summary(Object e) {
        if (e instanceof Truck t) return "Maşın " + t.getPlate();
        if (e instanceof Driver d) return "Sürücü " + d.getFullName();
        if (e instanceof Customer c) return "Müştəri " + c.getName();
        if (e instanceof StaffUser u) return "İşçi " + u.getFullName() + " <" + u.getEmail() + "> (" + u.getRole() + ")";
        if (e instanceof SiteContent) return "Saytın məzmunu";
        return e.getClass().getSimpleName();
    }

    private static Long id(Object id) {
        return id instanceof Number n ? n.longValue() : null;
    }
}
