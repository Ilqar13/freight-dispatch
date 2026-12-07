package az.freight.config;

import az.freight.entity.StaffUser;
import az.freight.enums.StaffRole;
import az.freight.repository.StaffUserRepository;
import az.freight.util.EmailUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Bazada heç bir işçi yoxdursa ilk SUPER_ADMIN-i yaradır.
 * E-poçt və parol mühit dəyişənlərindən: STAFF_ADMIN_EMAIL, STAFF_ADMIN_PASSWORD.
 * Yalnız "dev" profilində parol verilməyibsə test parolu (Admin1234) işlədilir; produksiyada parolsuz yaradılmır.
 */
@Component
public class StaffBootstrap implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(StaffBootstrap.class);
    private static final String DEV_PASSWORD = "Admin1234";

    private final StaffUserRepository users;
    private final PasswordEncoder encoder;
    private final Environment env;
    private final String email;
    private final String password;

    public StaffBootstrap(StaffUserRepository users, PasswordEncoder encoder, Environment env,
                          @Value("${staff.bootstrap.email:admin@freight.local}") String email,
                          @Value("${staff.bootstrap.password:}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.env = env;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(String... args) {
        if (users.count() > 0) {
            return;
        }
        boolean dev = env.acceptsProfiles(Profiles.of("dev"));
        String pwd = password == null || password.isBlank() ? (dev ? DEV_PASSWORD : null) : password;
        if (pwd == null) {
            log.warn("İşçi yoxdur və STAFF_ADMIN_PASSWORD verilməyib: super admin yaradılmadı. "
                    + "STAFF_ADMIN_EMAIL və STAFF_ADMIN_PASSWORD təyin edib yenidən işə salın.");
            return;
        }
        StaffUser u = new StaffUser();
        u.setFullName("Super Admin");
        u.setEmail(EmailUtil.normalize(email));
        u.setRole(StaffRole.SUPER_ADMIN);
        u.setPasswordHash(encoder.encode(pwd));
        users.save(u);
        if (dev && (password == null || password.isBlank())) {
            log.info("Super admin yaradıldı: {} / {} (yalnız dev). Daxil olub parolu dəyişin.", u.getEmail(), DEV_PASSWORD);
        } else {
            log.info("Super admin yaradıldı: {}", u.getEmail());
        }
    }
}
