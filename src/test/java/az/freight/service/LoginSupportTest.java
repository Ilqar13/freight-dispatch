package az.freight.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.freight.entity.Driver;
import az.freight.exception.ApiException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class LoginSupportTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final LoginSupport login = new LoginSupport(encoder);

    private static HttpStatus status(Throwable e) {
        return ((ApiException) e).status();
    }

    /** Bazanı təqlid edir: atomik UPDATE-lərin nəticəsini Driver obyektinə yazır. */
    private static LoginCounter fakeDb(Driver d, AtomicInteger increments, AtomicInteger resets) {
        return new LoginCounter(
                id -> { increments.incrementAndGet(); d.setFailedAttempts(d.getFailedAttempts() + 1); return 1; },
                (id, max, until) -> {
                    if (d.getFailedAttempts() < max) return 0;
                    d.setLockedUntil(until);
                    d.setFailedAttempts(0);
                    return 1;
                },
                id -> { resets.incrementAndGet(); d.setFailedAttempts(0); d.setLockedUntil(null); return 1; });
    }

    private static Driver driver() {
        Driver d = new Driver();
        d.setId(1L);
        return d;
    }

    @Test
    void fiveWrongAttemptsLockTheAccount() {
        Driver d = driver();
        String hash = encoder.encode("654321");
        AtomicInteger increments = new AtomicInteger();
        AtomicInteger locks = new AtomicInteger();
        LoginCounter db = fakeDb(d, increments, new AtomicInteger());
        for (int i = 0; i < LoginSupport.MAX_FAILED; i++) {
            assertThatThrownBy(() -> login.verify(d, "000000", hash, "yanlış", db, locks::incrementAndGet))
                    .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.UNAUTHORIZED));
        }
        assertThat(increments.get()).as("hər səhv cəhd bazada ayrıca sayılır").isEqualTo(LoginSupport.MAX_FAILED);
        assertThat(locks.get()).isEqualTo(1);
        assertThat(d.getLockedUntil()).isAfter(Instant.now());
        // blok altında düzgün PİN də qəbul olunmur
        assertThatThrownBy(() -> login.verify(d, "654321", hash, "yanlış", db, null))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    @Test
    void successResetsCounterOnlyWhenNeeded() {
        Driver d = driver();
        d.setFailedAttempts(3);
        AtomicInteger resets = new AtomicInteger();
        LoginCounter db = fakeDb(d, new AtomicInteger(), resets);
        String hash = encoder.encode("654321");
        login.verify(d, "654321", hash, "yanlış", db, null);
        login.succeeded(d, db);
        assertThat(d.getFailedAttempts()).isZero();
        assertThat(d.getLockedUntil()).isNull();
        // sayğac artıq sıfırdır: bazaya boş UPDATE göndərilmir
        login.succeeded(d, db);
        assertThat(resets.get()).isEqualTo(1);
    }

    @Test
    void unknownAccountIs401() {
        assertThatThrownBy(() -> login.verify(null, "x", null, "yanlış", null, null))
                .satisfies(e -> assertThat(status(e)).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void tokensAreHashedAndChecked() {
        LoginSupport.Issued t = login.issue(12);
        assertThat(t.hash()).isEqualTo(login.hashOf(" " + t.token() + " "));
        assertThat(t.hash()).isNotEqualTo(t.token());
        assertThatThrownBy(() -> login.hashOf(" ")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> login.requireAlive(Instant.now().minusSeconds(1))).isInstanceOf(ApiException.class);
    }
}
