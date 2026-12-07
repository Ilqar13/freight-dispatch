package az.freight.notification.push;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Firebase yalnız push.firebase.enabled=true olanda qoşulur.
 * Açar faylı tapılmasa tətbiq başlamır: səhv konfiqurasiya səssiz qalmasın.
 */
@Configuration
@EnableConfigurationProperties(PushProperties.class)
public class FirebaseConfig {

    private static final Logger log = LoggerFactory.getLogger(FirebaseConfig.class);

    @Bean
    @ConditionalOnProperty(name = "push.firebase.enabled", havingValue = "true")
    public FirebaseMessaging firebaseMessaging(PushProperties props) throws IOException {
        FirebaseApp app;
        if (FirebaseApp.getApps().isEmpty()) {
            GoogleCredentials credentials;
            if (props.credentials() == null || props.credentials().isBlank()) {
                credentials = GoogleCredentials.getApplicationDefault();
            } else {
                try (InputStream in = new FileInputStream(props.credentials())) {
                    credentials = GoogleCredentials.fromStream(in);
                }
            }
            FirebaseOptions.Builder options = FirebaseOptions.builder().setCredentials(credentials);
            if (props.projectId() != null && !props.projectId().isBlank()) {
                options.setProjectId(props.projectId());
            }
            app = FirebaseApp.initializeApp(options.build());
            log.info("Firebase push qoşuldu (layihə: {})", props.projectId());
        } else {
            app = FirebaseApp.getInstance();
        }
        return FirebaseMessaging.getInstance(app);
    }
}
