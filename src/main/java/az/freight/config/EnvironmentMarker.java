package az.freight.config;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Tətbiq hər başlayanda bazaya hansı profillə işlədiyini yazır (app_env).
 * scripts/analytics/demo-data.sql bu qeydə baxır və "prod" bazada işləməkdən imtina edir.
 */
@Component
public class EnvironmentMarker implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EnvironmentMarker.class);
    private static final int MAX = 50;   // app_env.env VARCHAR(50)

    private final JdbcTemplate jdbc;
    private final Environment env;

    public EnvironmentMarker(JdbcTemplate jdbc, Environment env) {
        this.jdbc = jdbc;
        this.env = env;
    }

    @Override
    public void run(ApplicationArguments args) {
        String name = label(env.getActiveProfiles());
        try {
            jdbc.update("""
                    INSERT INTO app_env (id, env, updated_at) VALUES (1, ?, now())
                    ON CONFLICT (id) DO UPDATE SET env = EXCLUDED.env, updated_at = now()
                    """, name);
        } catch (RuntimeException ex) {
            // Bu yalnız qoruyucu qeyddir: yazıla bilməsə tətbiq dayanmamalıdır
            log.warn("app_env yazılmadı: {}", ex.getMessage());
        }
    }

    /**
     * Profil adları: təkrarlar atılır, "prod" (varsa) həmişə birinci gəlir ki, 50 simvola qısaldılanda itməsin
     * (demo-data.sql məhz "prod" sözünü axtarır).
     */
    static String label(String[] profiles) {
        if (profiles == null || profiles.length == 0) return "default";
        Set<String> set = new LinkedHashSet<>();
        Arrays.stream(profiles).map(String::trim).filter(p -> p.toLowerCase().contains("prod")).forEach(set::add);
        Arrays.stream(profiles).map(String::trim).filter(p -> !p.isEmpty()).forEach(set::add);
        String joined = String.join(",", set);
        return joined.length() <= MAX ? joined : joined.substring(0, MAX);
    }
}
