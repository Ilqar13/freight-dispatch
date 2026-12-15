package az.freight.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Audit jurnalı: kim, nə vaxt, hansı obyekti, necə dəyişdi. Yazı çağıranın tranzaksiyasındadır — dəyişiklik geri
 * qaytarılsa, jurnal sətri də qalmır. Varlıqların dəyişikliyi {@link AuditEntityListener}-dən avtomatik gəlir;
 * JDBC ilə saxlanan şeylər (avtopilot ayarları) və hadisələr (GPS rəddi) {@link #record} ilə yazılır.
 */
@Service
public class AuditLog {

    private static final Logger log = LoggerFactory.getLogger(AuditLog.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final int keepDays;

    public AuditLog(JdbcTemplate jdbc, ObjectMapper json, @Value("${audit.keep-days:365}") int keepDays) {
        this.jdbc = jdbc;
        this.json = json;
        this.keepDays = keepDays;
    }

    public void record(String action, String entityType, Long entityId, String summary, Map<String, ?> changes) {
        record(AuditActor.current(), action, entityType, entityId, summary, changes);
    }

    public void record(AuditActor actor, String action, String entityType, Long entityId, String summary,
                       Map<String, ?> changes) {
        String changesJson = null;
        if (changes != null && !changes.isEmpty()) {
            try {
                changesJson = json.writeValueAsString(changes);
            } catch (JsonProcessingException e) {
                log.warn("Audit dəyişiklikləri JSON-a çevrilmədi: {}", e.getMessage());
            }
        }
        jdbc.update("INSERT INTO audit_log (actor, actor_type, action, entity_type, entity_id, summary, changes) "
                        + "VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb))",
                cut(actor.name(), 300), actor.type(), action, entityType, entityId, cut(summary, 500), changesJson);
    }

    /** Admin üçün axtarış: hər filtr istəyə bağlıdır; ən yenisi əvvəldə. */
    public Page<AuditEntryDto> search(String entityType, Long entityId, String actor, String action,
                                      Instant from, Instant to, Pageable page) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (entityType != null && !entityType.isBlank()) { where.append(" AND entity_type = ?"); args.add(entityType.trim()); }
        if (entityId != null) { where.append(" AND entity_id = ?"); args.add(entityId); }
        if (actor != null && !actor.isBlank()) {
            where.append(" AND actor ILIKE ?");
            args.add("%" + actor.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (action != null && !action.isBlank()) { where.append(" AND action = ?"); args.add(action.trim()); }
        if (from != null) { where.append(" AND at >= ?"); args.add(Timestamp.from(from)); }
        if (to != null) { where.append(" AND at < ?"); args.add(Timestamp.from(to)); }

        Long total = jdbc.queryForObject("SELECT count(*) FROM audit_log" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(page.getPageSize());
        pageArgs.add(page.getOffset());
        List<AuditEntryDto> rows = jdbc.query(
                "SELECT id, at, actor, actor_type, action, entity_type, entity_id, summary, changes::text AS changes "
                        + "FROM audit_log" + where + " ORDER BY at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new AuditEntryDto(rs.getLong("id"), rs.getTimestamp("at").toInstant(), rs.getString("actor"),
                        rs.getString("actor_type"), rs.getString("action"), rs.getString("entity_type"),
                        (Long) rs.getObject("entity_id", Long.class), rs.getString("summary"), parse(rs.getString("changes"))),
                pageArgs.toArray());
        return new PageImpl<>(rows, page, total == null ? 0 : total);
    }

    private JsonNode parse(String s) {
        if (s == null) return null;
        try {
            return json.readTree(s);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    @SchedulerLock(name = "audit-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Scheduled(cron = "0 50 3 * * *")
    public void purge() {
        int n = jdbc.update("DELETE FROM audit_log WHERE at < now() - make_interval(days => ?)", keepDays);
        if (n > 0) log.info("Audit jurnalından {} gündən köhnə {} sətir silindi", keepDays, n);
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
