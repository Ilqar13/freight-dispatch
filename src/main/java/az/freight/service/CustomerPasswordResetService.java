package az.freight.service;

import az.freight.entity.Customer;
import az.freight.enums.CustomerStatus;
import az.freight.exception.ApiException;
import az.freight.notification.MailNotifier;
import az.freight.repository.CustomerRepository;
import az.freight.repository.CustomerSessionRepository;
import az.freight.util.EmailUtil;
import az.freight.util.TokenUtil;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Müştərinin özünə parol bərpası: e-poçt → birdəfəlik link (30 dəq) → yeni parol.
 * Cavab həmişə eynidir (e-poçtun qeydiyyatda olub-olmadığı bəlli olmur). Yeni parol təyin olunanda bütün
 * sessiyalar bağlanır və blok sıfırlanır. E-poçt göndərmək üçün SMTP lazımdır (MAIL_ENABLED=true, MAIL_HOST...).
 */
@Service
public class CustomerPasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(CustomerPasswordResetService.class);
    static final Duration TTL = Duration.ofMinutes(30);
    public static final String SENT = "Bu e-poçt qeydiyyatdadırsa, parolu bərpa etmək üçün link göndərildi. Poçtunuzu yoxlayın.";

    private final CustomerRepository customers;
    private final CustomerSessionRepository sessions;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final MailNotifier mail;
    private final String appUrl;
    private final ApplicationEventPublisher events;

    public CustomerPasswordResetService(CustomerRepository customers, CustomerSessionRepository sessions, JdbcTemplate jdbc,
                                        PasswordEncoder encoder, MailNotifier mail, ApplicationEventPublisher events,
                                        @Value("${app.customer-url:http://localhost:5174}") String appUrl) {
        this.events = events;
        this.customers = customers;
        this.sessions = sessions;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.mail = mail;
        this.appUrl = appUrl.endsWith("/") ? appUrl.substring(0, appUrl.length() - 1) : appUrl;
    }

    @Transactional
    public void requestReset(String email) {
        Customer c = customers.findByEmail(EmailUtil.normalize(email)).orElse(null);
        if (c == null || c.getStatus() == CustomerStatus.BLOCKED) return;   // cavab eynidir
        if (!mail.enabled()) {
            log.warn("Parol bərpası istəndi, amma e-poçt (SMTP) qoşulmayıb: link göndərilmədi (müştəri {})", c.getId());
            return;
        }
        String token = TokenUtil.newToken();
        jdbc.update("DELETE FROM customer_password_reset WHERE customer_id = ?", c.getId());   // köhnə linklər etibarsız
        jdbc.update("INSERT INTO customer_password_reset (token_hash, customer_id, expires_at) VALUES (?, ?, ?)",
                TokenUtil.sha256(token), c.getId(), Timestamp.from(Instant.now().plus(TTL)));
        // Məktub commit-dən SONRA, ayrı axında gedir: SMTP yavaş olsa sorğu gözləmir və cavab müddəti
        // e-poçtun qeydiyyatda olub-olmadığını bildirmir (tapılmayan e-poçtda da cavab eyni sürətlə qayıdır)
        events.publishEvent(new ResetMailRequested(c.getEmail(), c.getContactName(), appUrl + "/portal?reset=" + token));
    }

    /** Göndəriləcək məktub (token yalnız linkdədir, loga yazılmır). */
    public record ResetMailRequested(String to, String name, String link) {
        @Override
        public String toString() {
            return "ResetMailRequested[to=" + to + "]";
        }
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendResetMail(ResetMailRequested m) {
        mail.send(m.to(), "Parolun bərpası — 166 yük daşıma",
                "Salam, " + m.name() + "!\n\n"
                        + "Parolunuzu dəyişmək üçün bu linkə keçin (30 dəqiqə etibarlıdır, bir dəfə işləyir):\n" + m.link() + "\n\n"
                        + "Bu sorğunu siz göndərməmisinizsə, bu məktubu nəzərə almayın: parolunuz dəyişməyəcək.");
    }

    @Transactional
    public void reset(String token, String newPassword) {
        String hash = TokenUtil.sha256(token.trim());
        List<Long> ids = jdbc.queryForList(
                "DELETE FROM customer_password_reset WHERE token_hash = ? AND expires_at > now() RETURNING customer_id",
                Long.class, hash);
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Link etibarsızdır və ya vaxtı keçib. Yenisini istəyin.");
        }
        Customer c = customers.findById(ids.get(0))
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Link etibarsızdır"));
        c.setPasswordHash(encoder.encode(newPassword));
        c.setFailedAttempts(0);
        c.setLockedUntil(null);
        customers.save(c);
        sessions.deleteByCustomer(c.getId());
        jdbc.update("DELETE FROM customer_password_reset WHERE customer_id = ?", c.getId());
    }

    @Scheduled(cron = "0 50 * * * *")
    @SchedulerLock(name = "customer-password-reset-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Transactional
    public void purgeExpired() {
        jdbc.update("DELETE FROM customer_password_reset WHERE expires_at < now()");
    }
}
