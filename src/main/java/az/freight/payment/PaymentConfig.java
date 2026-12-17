package az.freight.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.client.RestClient;

/** payments.provider: none | epoint | dev. "dev" prod profilində qadağandır. */
@Configuration
public class PaymentConfig {

    private static final Logger log = LoggerFactory.getLogger(PaymentConfig.class);

    @Bean
    ActiveGateway activeGateway(PaymentsProperties props, ObjectMapper json, Environment env) {
        boolean prod = Arrays.asList(env.getActiveProfiles()).contains("prod");
        switch (props.provider()) {
            case "epoint" -> {
                if (!props.epoint().configured()) {
                    log.warn("payments.provider=epoint, amma EPOINT_PUBLIC_KEY/EPOINT_PRIVATE_KEY yoxdur: kartla ödəniş söndürülüb");
                    return new ActiveGateway(null);
                }
                return new ActiveGateway(new EpointGateway(props, json, RestClient.builder()));
            }
            case "dev" -> {
                if (prod) {
                    log.error("payments.provider=dev prod-da istifadə oluna bilməz: kartla ödəniş söndürülüb");
                    return new ActiveGateway(null);
                }
                log.warn("Kartla ödəniş SINAQ rejimindədir (dev): həqiqi pul alınmır");
                return new ActiveGateway(new DevGateway(props));
            }
            default -> {
                return new ActiveGateway(null);
            }
        }
    }
}
