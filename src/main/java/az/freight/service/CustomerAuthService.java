package az.freight.service;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import az.freight.dto.CustomerLoginRequest;
import az.freight.dto.CustomerLoginResponse;
import az.freight.entity.Customer;
import az.freight.entity.CustomerSession;
import az.freight.enums.CustomerStatus;
import az.freight.exception.ApiException;
import az.freight.mapper.CustomerMapper;
import az.freight.repository.CustomerRepository;
import az.freight.repository.CustomerSessionRepository;
import az.freight.util.EmailUtil;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Müştəri girişi: telefon + parol. Mexanizm sürücü girişi ilə eynidir (token hash-i, 5 uğursuz cəhd = 5 dəq blok). */
@Service
public class CustomerAuthService {

    private static final Logger log = LoggerFactory.getLogger(CustomerAuthService.class);
    private static final String BAD_CREDENTIALS = "E-poçt və ya parol yanlışdır";

    private final CustomerRepository customers;
    private final CustomerSessionRepository sessions;
    private final CustomerMapper mapper;
    private final LoginSupport login;
    private final long sessionHours;

    public CustomerAuthService(CustomerRepository customers, CustomerSessionRepository sessions,
                               CustomerMapper mapper, LoginSupport login,
                               @Value("${customer.session-hours:24}") long sessionHours) {
        this.customers = customers;
        this.sessions = sessions;
        this.mapper = mapper;
        this.login = login;
        this.sessionHours = sessionHours;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public CustomerLoginResponse login(CustomerLoginRequest req) {
        Customer found = customers.findByEmail(EmailUtil.normalize(req.getEmail())).orElse(null);
        Customer c = login.verify(found, req.getPassword(), found == null ? null : found.getPasswordHash(),
                BAD_CREDENTIALS, counter(), null);
        // Blok yalnız düzgün paroldan sonra deyilir: əks halda hesabın mövcudluğu bəlli olardı
        if (c.getStatus() == CustomerStatus.BLOCKED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Hesab bloklanıb. Dispetçerlə əlaqə saxlayın");
        }
        login.succeeded(c, counter());

        LoginSupport.Issued t = login.issue(sessionHours);
        CustomerSession s = new CustomerSession();
        s.setTokenHash(t.hash());
        s.setCustomerId(c.getId());
        s.setExpiresAt(t.expiresAt());
        sessions.save(s);
        return new CustomerLoginResponse(t.token(), s.getExpiresAt(), mapper.toDto(c));
    }

    @Transactional(readOnly = true)
    public Customer authenticate(String token) {
        CustomerSession s = login.requireAlive(sessions.findById(login.hashOf(token)).orElse(null),
                CustomerSession::getExpiresAt);
        Customer c = customers.findById(s.getCustomerId()).orElse(null);
        if (c == null || c.getStatus() == CustomerStatus.BLOCKED) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Hesab aktiv deyil");
        }
        return c;
    }

    @Transactional
    public void logout(String token) {
        String hash = LoginSupport.hashOrNull(token);
        if (hash != null) sessions.deleteById(hash);
    }

    @SchedulerLock(name = "customer-sessions-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Scheduled(cron = "0 30 * * * *")
    @Transactional
    public void purgeExpiredSessions() {
        int n = sessions.deleteExpired(Instant.now());
        if (n > 0) log.debug("{} köhnə müştəri sessiyası silindi", n);
    }

    /** Uğursuz giriş sayğacı bazada atomik yenilənir (LoginCounter). */
    private LoginCounter counter() {
        return new LoginCounter(customers::incrementFailedAttempts, customers::lockIfReached, customers::resetFailedAttempts);
    }
}
