package az.freight.config;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebMvcConfig implements WebMvcConfigurer {

    private final DriverAuthInterceptor driverAuth;
    private final CustomerAuthInterceptor customerAuth;
    private final StaffAuthInterceptor staffAuth;
    private final RateLimitInterceptor rateLimit;

    /** Üç frontend tətbiqinin ünvanları (vergüllə). Dev-də Vite proxy işlədiyi üçün CORS lazım olmur. */
    @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:5174,http://localhost:5175}")
    private String[] allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Content-Type", StaffAuthInterceptor.HEADER,
                        DriverAuthInterceptor.HEADER, CustomerAuthInterceptor.HEADER)
                .maxAge(3600);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Birinci: IP limiti (giriş və qeydiyyat) — autentifikasiyadan əvvəl
        registry.addInterceptor(rateLimit)
                .addPathPatterns("/api/staff/login", "/api/customer/login", "/api/driver/login", "/api/customer/register");
        registry.addInterceptor(driverAuth)
                .addPathPatterns("/api/driver/**")
                .excludePathPatterns("/api/driver/login");
        registry.addInterceptor(customerAuth)
                .addPathPatterns("/api/customer/**")
                .excludePathPatterns("/api/customer/login", "/api/customer/register");
        // Qalan bütün /api/** dispetçer tətbiqinindir: X-Staff-Token + rol
        registry.addInterceptor(staffAuth)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/driver/**", "/api/customer/**", "/api/staff/login");
    }
}
