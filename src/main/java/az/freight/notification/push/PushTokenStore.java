package az.freight.notification.push;

import az.freight.notification.RecipientType;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** push_token cədvəli. */
@Repository
@RequiredArgsConstructor
public class PushTokenStore {

    /** Göndərmə üçün: token və platforma. */
    public record Device(String token, PushPlatform platform) {}

    private static final RowMapper<Device> DEVICE =
            (rs, i) -> new Device(rs.getString("token"), PushPlatform.valueOf(rs.getString("platform")));

    private final JdbcTemplate jdbc;

    /**
     * Token yenidirsə yazır, varsa sahibini, platformanı və "son görülmə" vaxtını yeniləyir.
     * deviceId verilibsə: həmin cihazın bu istifadəçidəki köhnə tokenləri silinir (Firebase tokeni yeniləyəndə).
     */
    public void save(String token, RecipientType type, long recipientId, PushPlatform platform, String deviceId, String userAgent) {
        if (deviceId != null) {
            jdbc.update("""
                    DELETE FROM push_token
                     WHERE recipient_type = ? AND recipient_id = ? AND device_id = ? AND token <> ?
                    """, type.name(), recipientId, deviceId, token);
        }
        jdbc.update("""
                INSERT INTO push_token (token, recipient_type, recipient_id, platform, device_id, user_agent)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (token) DO UPDATE
                   SET recipient_type = EXCLUDED.recipient_type,
                       recipient_id   = EXCLUDED.recipient_id,
                       platform       = EXCLUDED.platform,
                       device_id      = EXCLUDED.device_id,
                       user_agent     = EXCLUDED.user_agent,
                       last_seen_at   = now()
                """, token, type.name(), recipientId, platform.name(), deviceId, userAgent);
    }

    /** Yalnız öz tokenini silə bilər (başqasının tokenini bilsə belə). */
    public int delete(String token, RecipientType type, long recipientId) {
        return jdbc.update("DELETE FROM push_token WHERE token = ? AND recipient_type = ? AND recipient_id = ?",
                token, type.name(), recipientId);
    }

    public int countFor(RecipientType type, long recipientId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM push_token WHERE recipient_type = ? AND recipient_id = ?",
                Integer.class, type.name(), recipientId);
        return n == null ? 0 : n;
    }

    public List<String> tokensFor(RecipientType type, long recipientId) {
        return jdbc.queryForList("SELECT token FROM push_token WHERE recipient_type = ? AND recipient_id = ?",
                String.class, type.name(), recipientId);
    }

    /** Dispetçer lenti: yalnız aktiv əməliyyat rolları (redaktor bildiriş almır). */
    public List<Device> staffDevices() {
        return jdbc.query("""
                SELECT t.token, t.platform
                  FROM push_token t
                  JOIN staff_user u ON u.id = t.recipient_id
                 WHERE t.recipient_type = 'STAFF'
                   AND u.active
                   AND u.role IN ('SUPER_ADMIN', 'ADMIN', 'DISPATCHER')
                """, DEVICE);
    }

    /** Aktiv olmayan sürücü/müştəri cihazlarına göndərilmir. */
    public List<Device> activeDevicesFor(RecipientType type, long recipientId) {
        String sql = switch (type) {
            case DRIVER -> """
                    SELECT t.token, t.platform FROM push_token t JOIN driver d ON d.id = t.recipient_id
                     WHERE t.recipient_type = 'DRIVER' AND t.recipient_id = ? AND d.active
                    """;
            case CUSTOMER -> """
                    SELECT t.token, t.platform FROM push_token t JOIN customer c ON c.id = t.recipient_id
                     WHERE t.recipient_type = 'CUSTOMER' AND t.recipient_id = ? AND c.status <> 'BLOCKED'
                    """;
            case STAFF -> "SELECT token, platform FROM push_token WHERE recipient_type = 'STAFF' AND recipient_id = ?";
        };
        return jdbc.query(sql, DEVICE, recipientId);
    }

    public void deleteTokens(List<String> tokens) {
        if (tokens.isEmpty()) return;
        jdbc.batchUpdate("DELETE FROM push_token WHERE token = ?", tokens, tokens.size(),
                (ps, token) -> ps.setString(1, token));
    }

    /** Uzun müddət yenilənməyən tokenlər (cihaz atılıb, tətbiq silinib, brauzer təmizlənib). */
    public int purgeStale(int days) {
        return jdbc.update("DELETE FROM push_token WHERE last_seen_at < now() - make_interval(days => ?)", days);
    }
}
