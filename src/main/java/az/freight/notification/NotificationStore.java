package az.freight.notification;

import java.sql.Timestamp;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** notification cədvəli və "son görülən" id-lər (JDBC: sadə sorğular, entity lazım deyil). */
@Repository
@RequiredArgsConstructor
public class NotificationStore {

    private static final int PAGE = 30;
    private final JdbcTemplate jdbc;

    private static final RowMapper<NotificationDto> ROW = (rs, i) -> new NotificationDto(
            rs.getLong("id"), (Long) rs.getObject("order_id"), rs.getString("order_no"), rs.getString("kind"),
            rs.getString("title"), rs.getString("body"), rs.getTimestamp("created_at").toInstant(),
            rs.getObject("r_stars") == null ? null : new NotificationDto.Rating(rs.getInt("r_stars"), rs.getString("r_comment")));

    private static final String SELECT = """
            SELECT n.id, n.order_id, o.order_no, n.kind, n.title, n.body, n.created_at, r.stars AS r_stars, r.comment AS r_comment
            FROM notification n LEFT JOIN orders o ON o.id = n.order_id
                 LEFT JOIN order_rating r ON r.order_id = n.order_id AND n.recipient_type = 'CUSTOMER' AND n.kind = 'DELIVERED'
            """;

    @Transactional
    public NotificationDto insert(RecipientType type, Long recipientId, Long orderId, String kind, String title, String body) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement(
                    "INSERT INTO notification (recipient_type, recipient_id, order_id, kind, title, body) VALUES (?,?,?,?,?,?)",
                    new String[] {"id"});
            ps.setString(1, type.name());
            ps.setObject(2, recipientId);
            ps.setObject(3, orderId);
            ps.setString(4, kind);
            ps.setString(5, cut(title, 200));
            ps.setString(6, cut(body, 1000));
            return ps;
        }, keys);
        long id = keys.getKey().longValue();
        return jdbc.queryForObject(SELECT + " WHERE n.id = ?", ROW, id);
    }

    public List<NotificationDto> latest(RecipientType type, Long recipientId) {
        return type == RecipientType.STAFF
                ? jdbc.query(SELECT + " WHERE n.recipient_type = 'STAFF' ORDER BY n.id DESC LIMIT " + PAGE, ROW)
                : jdbc.query(SELECT + " WHERE n.recipient_type = ? AND n.recipient_id = ? ORDER BY n.id DESC LIMIT " + PAGE,
                        ROW, type.name(), recipientId);
    }

    public long unread(RecipientType type, Long recipientId, long seenId) {
        Long n = type == RecipientType.STAFF
                ? jdbc.queryForObject("SELECT count(*) FROM notification WHERE recipient_type = 'STAFF' AND id > ?", Long.class, seenId)
                : jdbc.queryForObject("SELECT count(*) FROM notification WHERE recipient_type = ? AND recipient_id = ? AND id > ?",
                        Long.class, type.name(), recipientId, seenId);
        return n == null ? 0 : n;
    }

    /** İstifadəçinin "son görülən" id-si: staff üçün işçinin id-si, digərləri üçün müştəri/sürücü id-si. */
    public long seenId(RecipientType type, Long userId) {
        Long v = jdbc.queryForObject("SELECT notifications_seen_id FROM " + type.table + " WHERE id = ?", Long.class, userId);
        return v == null ? 0 : v;
    }

    /** Yalnız irəli: köhnə id göndərilsə dəyişmir. */
    @Transactional
    public void markSeen(RecipientType type, Long userId, long lastId) {
        jdbc.update("UPDATE " + type.table + " SET notifications_seen_id = GREATEST(notifications_seen_id, ?) WHERE id = ?",
                lastId, userId);
    }

    @Transactional
    public int purgeOlderThanDays(int days) {
        return jdbc.update("DELETE FROM notification WHERE created_at < ?",
                Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(days))));
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
