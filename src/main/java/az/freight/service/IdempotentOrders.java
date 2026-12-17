package az.freight.service;

import az.freight.dto.OrderDto;
import az.freight.exception.ApiException;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * İkiqat sifarişə qarşı ({@code Idempotency-Key} başlığı). Tətbiq forma açılanda bir açar yaradır və göndərəndə
 * onu başlıqda verir. Eyni açarla ikinci sorğu (iki dəfə basmaq, şəbəkə xətasından sonra avtomatik təkrar)
 * yeni sifariş yaratmır — birinci sifariş qaytarılır.
 *
 * <p>Eyni anda gələn iki sorğu: hər ikisi sifariş yaradır, amma açarı yalnız biri yaza bilər (birincili açar);
 * ikincinin tranzaksiyası geri qaytarılır və o da birinci sifarişi qaytarır. Açar 24 saat saxlanır.
 * Başlıq yoxdursa — əvvəlki kimi işləyir (köhnə klientlər).
 */
@Service
public class IdempotentOrders {

    private static final Logger log = LoggerFactory.getLogger(IdempotentOrders.class);
    public static final String HEADER = "Idempotency-Key";
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._:-]{8,100}");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public IdempotentOrders(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
    }

    /**
     * @param scope   açarın sahibi ({@code CUSTOMER:5}, {@code STAFF:3})
     * @param key     başlıqdakı açar (null — yoxlama yoxdur)
     * @param create  sifarişi yaradır (bu tranzaksiyaya qoşulur)
     * @param load    artıq yaradılmış sifarişi açarın sahibinə göstərilən formada qaytarır
     */
    public OrderDto create(String scope, String key, Supplier<OrderDto> create, Function<Long, OrderDto> load) {
        if (key == null || key.isBlank()) return create.get();
        String k = key.trim();
        if (!VALID.matcher(k).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, HEADER + " 8-100 simvol olmalıdır (hərf, rəqəm, . _ : -)");
        }
        Long existing = find(scope, k);
        if (existing != null) {
            log.info("Təkrar sifariş sorğusu ({}): yeni sifariş yaradılmadı, #{} qaytarıldı", scope, existing);
            return load.apply(existing);
        }
        try {
            return tx.execute(status -> {
                OrderDto created = create.get();
                jdbc.update("INSERT INTO idempotency_key (scope, idem_key, order_id) VALUES (?, ?, ?)", scope, k, created.getId());
                return created;
            });
        } catch (DataIntegrityViolationException e) {
            // Eyni açarla paralel sorğu bizdən tez yazdı: bizim sifariş geri qaytarıldı, onunkunu göstəririk
            Long winner = find(scope, k);
            if (winner == null) throw e;
            log.info("Paralel təkrar sifariş sorğusu ({}): #{} qaytarıldı", scope, winner);
            return load.apply(winner);
        }
    }

    private Long find(String scope, String key) {
        List<Long> ids = jdbc.queryForList("SELECT order_id FROM idempotency_key WHERE scope = ? AND idem_key = ?",
                Long.class, scope, key);
        return ids.isEmpty() ? null : ids.get(0);
    }

    @SchedulerLock(name = "idempotency-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Scheduled(cron = "0 25 * * * *")
    public void purge() {
        int n = jdbc.update("DELETE FROM idempotency_key WHERE created_at < now() - interval '24 hours'");
        if (n > 0) log.info("Köhnə idempotency açarları silindi: {}", n);
    }
}
