package az.freight.config;

import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Planlı işlər üçün paylanmış kilid (ShedLock, cədvəl V110). İkinci server qalxanda avtopilot, nasazlıq təkrarı və
 * təmizlik işləri iki dəfə işləməsin. Vaxt bazanın saatı ilə (serverlərin saatı fərqli ola bilər).
 * Qeyd: SSE ping və yaddaşdakı limit təmizliyi kilidlənmir — onlar hər instansın öz yaddaşındadır.
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
public class SchedulingLockConfig {

    @Bean
    public LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }
}
