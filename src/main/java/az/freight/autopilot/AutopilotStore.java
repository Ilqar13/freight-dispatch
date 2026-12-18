package az.freight.autopilot;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import az.freight.live.LiveChange;
import az.freight.live.LiveFeed;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Avtopilotun cədvəlləri: ayarlar, qərarlar, sifarişdəki qeyd və təyinatın təsdiq müddəti. */
@Repository
@RequiredArgsConstructor
public class AutopilotStore {

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ ayarlar

    private static final RowMapper<AutopilotSettings> SETTINGS = (rs, i) -> new AutopilotSettings(
            AutopilotMode.valueOf(rs.getString("mode")),
            rs.getDouble("max_pickup_km"),
            rs.getInt("confirm_minutes"),
            rs.getInt("max_attempts"),
            rs.getDouble("max_tons"),
            rs.getBoolean("skip_hazardous"),
            rs.getBoolean("urgent_auto"),
            rs.getObject("work_from", LocalTime.class),
            rs.getObject("work_to", LocalTime.class),
            rs.getInt("lead_hours"),
            toInstant(rs.getTimestamp("active_since")),
            rs.getString("updated_by"),
            toInstant(rs.getTimestamp("updated_at")));

    public AutopilotSettings settings() {
        return jdbc.queryForObject("SELECT * FROM autopilot_settings WHERE id = 1", SETTINGS);
    }

    public void saveSettings(AutopilotSettings s, Instant activeSince, String by) {
        jdbc.update("""
                UPDATE autopilot_settings
                   SET mode = ?, max_pickup_km = ?, confirm_minutes = ?, max_attempts = ?, max_tons = ?,
                       skip_hazardous = ?, urgent_auto = ?, work_from = ?, work_to = ?, lead_hours = ?,
                       active_since = ?, updated_by = ?, updated_at = now()
                 WHERE id = 1
                """, s.mode().name(), s.maxPickupKm(), s.confirmMinutes(), s.maxAttempts(), s.maxTons(),
                s.skipHazardous(), s.urgentAuto(), s.workFrom(), s.workTo(), s.leadHours(),
                activeSince == null ? null : Timestamp.from(activeSince), by);
    }

    // ------------------------------------------------------------------ qərarlar

    public record Decision(long id, long orderId, String action, Long truckId, String plate, Double score,
                           String reason, Instant createdAt) {}

    private static final RowMapper<Decision> DECISION = (rs, i) -> new Decision(
            rs.getLong("id"), rs.getLong("order_id"), rs.getString("action"),
            (Long) rs.getObject("truck_id", Long.class), rs.getString("plate"),
            (Double) rs.getObject("score", Double.class), rs.getString("reason"),
            toInstant(rs.getTimestamp("created_at")));

    public void decide(long orderId, String action, Long truckId, Double score, String reason) {
        jdbc.update("INSERT INTO autopilot_decision (order_id, action, truck_id, score, reason) VALUES (?, ?, ?, ?, ?)",
                orderId, action, truckId, score, cut(reason, 500));
        LiveFeed.record(LiveChange.of("AUTOPILOT", orderId, orderId, truckId, action));
    }

    public Optional<Decision> last(long orderId) {
        return jdbc.query("""
                SELECT d.*, t.plate FROM autopilot_decision d LEFT JOIN truck t ON t.id = d.truck_id
                 WHERE d.order_id = ? ORDER BY d.id DESC LIMIT 1
                """, DECISION, orderId).stream().findFirst();
    }

    public List<Decision> forOrder(long orderId) {
        return jdbc.query("""
                SELECT d.*, t.plate FROM autopilot_decision d LEFT JOIN truck t ON t.id = d.truck_id
                 WHERE d.order_id = ? ORDER BY d.id DESC LIMIT 100
                """, DECISION, orderId);
    }

    public List<Decision> recent(int limit) {
        return jdbc.query("""
                SELECT d.*, t.plate FROM autopilot_decision d LEFT JOIN truck t ON t.id = d.truck_id
                 ORDER BY d.id DESC LIMIT ?
                """, DECISION, limit);
    }

    /** Bu sifariş üçün artıq sınanmış (cavab verməyən / imtina edən) maşınlar: bir daha təklif olunmur. */
    public List<Long> triedTrucks(long orderId) {
        return jdbc.queryForList("""
                SELECT DISTINCT truck_id FROM autopilot_decision
                 WHERE order_id = ? AND action IN ('TIMEOUT', 'DECLINED') AND truck_id IS NOT NULL
                """, Long.class, orderId);
    }

    public int attempts(long orderId) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM autopilot_decision WHERE order_id = ? AND action = 'ASSIGNED'", Integer.class, orderId);
        return n == null ? 0 : n;
    }

    public boolean has(long orderId, String action) {
        Boolean b = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM autopilot_decision WHERE order_id = ? AND action = ?)", Boolean.class, orderId, action);
        return Boolean.TRUE.equals(b);
    }

    public boolean touched(long orderId) {
        Boolean b = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM autopilot_decision WHERE order_id = ?)", Boolean.class, orderId);
        return Boolean.TRUE.equals(b);
    }

    // ------------------------------------------------------------------ sifariş və təyinat

    public void note(long orderId, String note) {
        // Hər dəqiqə eyni qeyd yazılır: yalnız həqiqətən dəyişəndə ekranlara xəbər ver
        String text = cut(note, 300);
        int n = jdbc.update("UPDATE orders SET autopilot_note = ? WHERE id = ? AND autopilot_note IS DISTINCT FROM ?",
                text, orderId, text);
        if (n > 0) LiveFeed.record(LiveChange.of("AUTOPILOT", orderId, orderId, null, "NOTE"));
    }

    public boolean isManualOnly(long orderId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT manual_only FROM orders WHERE id = ?", Boolean.class, orderId));
    }

    public void manualOnly(long orderId, boolean manual) {
        jdbc.update("UPDATE orders SET manual_only = ? WHERE id = ?", manual, orderId);
        LiveFeed.record(LiveChange.of("AUTOPILOT", orderId, orderId, null, "MANUAL"));
    }

    /** Avtopilotun baxmalı olduğu sifarişlər: gözləyir, "əl ilə" deyil; təcililər və köhnələr əvvəl. */
    public List<Long> pendingOrders(int limit) {
        return jdbc.queryForList("""
                SELECT id FROM orders
                 WHERE status = 'CREATED' AND NOT manual_only
                 ORDER BY urgent DESC, COALESCE(pickup_from, created_at), id
                 LIMIT ?
                """, Long.class, limit);
    }

    public void setDeadline(long assignmentId, Instant deadline) {
        jdbc.update("UPDATE assignment SET confirm_deadline = ? WHERE id = ?", Timestamp.from(deadline), assignmentId);
    }

    /** Sürücü "Qəbul et" basdı: yalnız müddət bitməmişsə. 1 = təsdiqləndi, 0 = artıq təsdiqlənib və ya müddət bitib. */
    public int confirmInTime(long assignmentId) {
        return jdbc.update("""
                UPDATE assignment SET confirmed_at = now()
                 WHERE id = ? AND confirmed_at IS NULL AND (confirm_deadline IS NULL OR confirm_deadline >= now())
                """, assignmentId);
    }

    /** Sürücü yola çıxdı: bu da təsdiq sayılır (müddət keçsə belə, hələ geri alınmayıbsa). */
    public void confirmAny(long assignmentId) {
        jdbc.update("UPDATE assignment SET confirmed_at = now() WHERE id = ? AND confirmed_at IS NULL", assignmentId);
    }

    /**
     * Təsdiq müddəti keçibmi — sətri kilidləyərək yoxlayır (eyni anda "Qəbul et" basılsa, ikisindən biri gözləyir).
     * true = hələ təsdiqlənməyib və müddət keçib: geri almaq olar.
     */
    public boolean lockExpired(long assignmentId) {
        Boolean b = jdbc.query("""
                SELECT confirmed_at IS NULL AND confirm_deadline IS NOT NULL AND confirm_deadline < now()
                  FROM assignment WHERE id = ? FOR UPDATE
                """, rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, assignmentId);
        return Boolean.TRUE.equals(b);
    }

    public record Expired(long assignmentId, long orderId, long truckId) {}

    /** Təsdiq müddəti keçmiş, hələ də aktiv olan (sifarişin son təyinatı) avtopilot təyinatları. */
    public List<Expired> expired() {
        return jdbc.query("""
                SELECT a.id, a.order_id, a.truck_id
                  FROM assignment a
                  JOIN orders o ON o.id = a.order_id
                 WHERE a.confirm_deadline IS NOT NULL AND a.confirmed_at IS NULL
                   AND a.confirm_deadline < now()
                   AND o.status = 'TRUCK_ASSIGNED'
                   AND a.id = (SELECT max(b.id) FROM assignment b WHERE b.order_id = a.order_id)
                 ORDER BY a.confirm_deadline
                 LIMIT 100
                """, (rs, i) -> new Expired(rs.getLong(1), rs.getLong(2), rs.getLong(3)));
    }

    // ------------------------------------------------------------------ statistika

    /** Son N saat üzrə qərarların sayı (action → say). */
    public Map<String, Long> counts(int hours) {
        Map<String, Long> out = new java.util.LinkedHashMap<>();
        jdbc.query("""
                SELECT action, count(*) FROM autopilot_decision
                 WHERE created_at > now() - make_interval(hours => ?)
                 GROUP BY action
                """, rs -> { out.put(rs.getString(1), rs.getLong(2)); }, hours);
        return out;
    }

    public record ReasonCount(String reason, long count) {}

    /** Ən çox rast gəlinən "niyə təyin olunmadı" səbəbləri. */
    public List<ReasonCount> topSkipReasons(int hours, int limit) {
        return jdbc.query("""
                SELECT split_part(reason, ':', 1) AS r, count(DISTINCT order_id)
                  FROM autopilot_decision
                 WHERE action IN ('SKIPPED', 'HANDED_BACK') AND created_at > now() - make_interval(hours => ?)
                 GROUP BY r ORDER BY 2 DESC LIMIT ?
                """, (rs, i) -> new ReasonCount(rs.getString(1), rs.getLong(2)), hours, limit);
    }

    /** Təklif rejimi: tövsiyə olunan maşın dispetçer tərəfindən olduğu kimi təyin edildimi. [qəbul, cəmi] */
    public long[] suggestionAcceptance(int hours) {
        return jdbc.queryForObject("""
                WITH s AS (
                    SELECT DISTINCT ON (d.order_id) d.order_id, d.truck_id, d.created_at
                      FROM autopilot_decision d
                     WHERE d.action = 'SUGGESTED' AND d.created_at > now() - make_interval(hours => ?)
                     ORDER BY d.order_id, d.id DESC
                ), first_assign AS (
                    SELECT s.order_id, s.truck_id AS suggested,
                           (SELECT a.truck_id FROM assignment a
                             WHERE a.order_id = s.order_id AND a.created_at >= s.created_at
                             ORDER BY a.id LIMIT 1) AS assigned
                      FROM s
                )
                SELECT count(*) FILTER (WHERE assigned = suggested), count(*) FILTER (WHERE assigned IS NOT NULL)
                  FROM first_assign
                """, (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2)}, hours);
    }

    /** Avtopilot təyinatlarında sürücülərin cavabı: [təsdiqlədi, cavab vermədi, imtina etdi], orta cavab saniyəsi. */
    public double[] driverResponse(int hours) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE confirmed_at IS NOT NULL),
                       (SELECT count(*) FROM autopilot_decision WHERE action = 'TIMEOUT' AND created_at > now() - make_interval(hours => ?)),
                       (SELECT count(*) FROM autopilot_decision WHERE action = 'DECLINED' AND created_at > now() - make_interval(hours => ?)),
                       COALESCE(avg(EXTRACT(EPOCH FROM (confirmed_at - created_at))) FILTER (WHERE confirmed_at IS NOT NULL), 0)
                  FROM assignment
                 WHERE confirm_deadline IS NOT NULL AND created_at > now() - make_interval(hours => ?)
                """, (rs, i) -> new double[]{rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getDouble(4)}, hours, hours, hours);
    }

    private static Instant toInstant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
