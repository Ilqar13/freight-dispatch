package az.freight.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import java.util.List;

@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final RateLimitInterceptor rateLimit;

    /**
     * API yalnız JSON qaytarır. Classpath-da XML çeviricisi (jackson-dataformat-xml / JAXB) olanda Spring onu JSON-dan
     * əvvəl qoyur və "Accept" başlığı göndərməyən klientlərə (Dart http, bəzi curl-lar) və brauzerə XML qaytarır.
     */
    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        converters.removeIf(c -> {
            String n = c.getClass().getName();
            return n.contains("Xml") || n.contains("Jaxb");
        });
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // IP limiti (giriş, qeydiyyat, parol bərpası). Autentifikasiya və rollar Spring Security-dədir
        // (az.freight.security.SecurityConfig); CORS da oradadır.
        registry.addInterceptor(rateLimit)
                .addPathPatterns("/api/staff/login", "/api/customer/login", "/api/driver/login", "/api/customer/register",
                        "/api/customer/password/forgot", "/api/customer/password/reset");
    }
}
