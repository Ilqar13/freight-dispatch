package az.freight.service;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import az.freight.dto.DriverDto;
import az.freight.dto.DriverLoginRequest;
import az.freight.dto.DriverLoginResponse;
import az.freight.entity.Driver;
import az.freight.entity.DriverSession;
import az.freight.entity.Truck;
import az.freight.exception.ApiException;
import az.freight.mapper.DriverMapper;
import az.freight.repository.DriverRepository;
import az.freight.repository.DriverSessionRepository;
import az.freight.repository.TruckRepository;
import az.freight.util.EmailUtil;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sürücü girişi: telefon + PİN. Uğurlu girişdə təsadüfi token verilir (bazada yalnız SHA-256 hash-i saxlanır).
 * 5 uğursuz cəhddən sonra hesab 5 dəqiqə bloklanır.
 */
@Service
public class DriverAuthService {

    private static final Logger log = LoggerFactory.getLogger(DriverAuthService.class);
    private static final String BAD_CREDENTIALS = "E-poçt və ya PİN yanlışdır";

    private final DriverRepository drivers;
    private final DriverSessionRepository sessions;
    private final TruckRepository trucks;
    private final DriverMapper mapper;
    private final LoginSupport login;
    private final long sessionHours;

    public DriverAuthService(DriverRepository drivers, DriverSessionRepository sessions, TruckRepository trucks,
                             DriverMapper mapper, LoginSupport login,
                             @Value("${driver.session-hours:12}") long sessionHours) {
        this.drivers = drivers;
        this.sessions = sessions;
        this.trucks = trucks;
        this.mapper = mapper;
        this.login = login;
        this.sessionHours = sessionHours;
    }

    /** Uğursuz cəhd sayğacı yazılsın deyə ApiException-da rollback olmur. */
    @Transactional(noRollbackFor = ApiException.class)
    public DriverLoginResponse login(DriverLoginRequest req) {
        Driver found = drivers.findByEmail(EmailUtil.normalize(req.getEmail())).orElse(null);
        Driver active = found != null && found.isActive() ? found : null;
        Driver driver = login.verify(active, req.getPin(), active == null ? null : active.getPinHash(), BAD_CREDENTIALS,
                counter(), null);
        login.succeeded(driver, counter());

        LoginSupport.Issued t = login.issue(sessionHours);
        DriverSession s = new DriverSession();
        s.setTokenHash(t.hash());
        s.setDriverId(driver.getId());
        s.setExpiresAt(t.expiresAt());
        sessions.save(s);
        return new DriverLoginResponse(t.token(), s.getExpiresAt(), toDto(driver));
    }

    /** Tokeni yoxlayır və sürücünü qaytarır; etibarsızdırsa 401. */
    @Transactional(readOnly = true)
    public Driver authenticate(String token) {
        DriverSession s = login.requireAlive(sessions.findById(login.hashOf(token)).orElse(null),
                DriverSession::getExpiresAt);
        Driver d = drivers.findById(s.getDriverId()).orElse(null);
        if (d == null || !d.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Hesab aktiv deyil");
        }
        return d;
    }

    @Transactional
    public void logout(String token) {
        String hash = LoginSupport.hashOrNull(token);
        if (hash != null) sessions.deleteById(hash);
    }

    @Transactional(readOnly = true)
    public DriverDto toDto(Driver d) {
        Truck t = d.getTruckId() == null ? null : trucks.findById(d.getTruckId()).orElse(null);
        return mapper.toDto(d, t, true);
    }

    @SchedulerLock(name = "driver-sessions-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Scheduled(cron = "0 15 * * * *")
    @Transactional
    public void purgeExpiredSessions() {
        int n = sessions.deleteExpired(Instant.now());
        if (n > 0) log.debug("{} köhnə sürücü sessiyası silindi", n);
    }

    /** Uğursuz giriş sayğacı bazada atomik yenilənir (LoginCounter). */
    private LoginCounter counter() {
        return new LoginCounter(drivers::incrementFailedAttempts, drivers::lockIfReached, drivers::resetFailedAttempts);
    }
}
