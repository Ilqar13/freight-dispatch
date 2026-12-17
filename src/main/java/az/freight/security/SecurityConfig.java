package az.freight.security;

import az.freight.service.CustomerAuthService;
import az.freight.service.DriverAuthService;
import az.freight.service.StaffAuthService;
import az.freight.util.ClientIp;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authorization.AuthorizationEventPublisher;
import org.springframework.security.authorization.SpringAuthorizationEventPublisher;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Spring Security: hər istifadəçi dünyası (realm) üçün ayrı {@link SecurityFilterChain}.
 *
 * <pre>
 *  @Order 1  /actuator/**       health, info açıq; qalanı ROLE_METRICS (Bearer METRICS_TOKEN)
 *  @Order 2  /api/customer/**   X-Customer-Token → ROLE_CUSTOMER   (giriş, qeydiyyat, parol bərpası açıq)
 *  @Order 3  /api/driver/**     X-Driver-Token   → ROLE_DRIVER     (giriş açıq)
 *  @Order 4  /api/**            X-Staff-Token    → rol iyerarxiyası:
 *              /api/staff/me, /logout, /password, /2fa/**   → STAFF (istənilən aktiv işçi)
 *              /api/staff/users/**, /api/audit/**            → ADMIN  (SUPER_ADMIN da)
 *              GET /api/site açıq;  PUT /api/site            → EDITOR (ADMIN, SUPER_ADMIN da)
 *              qalan hər şey                                  → DISPATCHER (ADMIN, SUPER_ADMIN da)
 *  @Order 5  qalan hər şey     /error və Swagger (yalnız dev-də aktiv) açıq, digəri bağlı (deny by default)
 * </pre>
 *
 * Tokenlər opaque-dir və bazada SHA-256 hash kimi saxlanır (JWT deyil): logout, parol dəyişikliyi və admin
 * sıfırlaması tokeni dərhal ləğv edir, mobil müqavilə (başlıqlar, cavab formatı) dəyişmir.
 * Sessiya yoxdur (STATELESS), CSRF lazım deyil (cookie işlənmir, token başlıqdadır).
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    /** Dispetçer rolları: yuxarıdakı aşağıdakının bütün hüquqlarını alır. STAFF — istənilən aktiv işçi. */
    static final String HIERARCHY = """
            ROLE_SUPER_ADMIN > ROLE_ADMIN
            ROLE_ADMIN > ROLE_DISPATCHER
            ROLE_ADMIN > ROLE_EDITOR
            ROLE_DISPATCHER > ROLE_STAFF
            ROLE_EDITOR > ROLE_STAFF
            """;

    private final SecurityErrorWriter errors;
    private final Set<String> trustedProxies;

    public SecurityConfig(ObjectMapper json, @Value("${rate-limit.trusted-proxies:}") String trustedProxies) {
        this.errors = new SecurityErrorWriter(json);
        this.trustedProxies = Arrays.stream(trustedProxies.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).map(ClientIp::clean).collect(Collectors.toUnmodifiableSet());
    }

    // ------------------------------------------------------------------ beans

    @Bean
    static RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy(HIERARCHY);
    }

    /**
     * Yalnız token provider-ləri. Spring Boot-un default istifadəçisi (konsola yazılan "generated password")
     * bu bean olduğu üçün yaranmır.
     */
    @Bean
    AuthenticationManager authenticationManager(StaffAuthService staff, CustomerAuthService customers,
                                                DriverAuthService drivers, RoleHierarchy hierarchy,
                                                ApplicationEventPublisher events) {
        ProviderManager manager = new ProviderManager(List.of(
                new StaffTokenAuthenticationProvider(staff, hierarchy),
                new CustomerTokenAuthenticationProvider(customers),
                new DriverTokenAuthenticationProvider(drivers)));
        manager.setAuthenticationEventPublisher(new DefaultAuthenticationEventPublisher(events));
        return manager;
    }

    /** İcazə rəddləri hadisə kimi yayılır: {@link SecurityAuditListener} loglayır və sayır. */
    @Bean
    AuthorizationEventPublisher authorizationEventPublisher(ApplicationEventPublisher events) {
        return new SpringAuthorizationEventPublisher(events);
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:5174,http://localhost:5175}")
            List<String> allowedOrigins) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(allowedOrigins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Content-Type", AuthAttributes.STAFF_HEADER,
                AuthAttributes.CUSTOMER_HEADER, AuthAttributes.DRIVER_HEADER, "Idempotency-Key"));
        cors.setExposedHeaders(List.of("Retry-After"));
        cors.setAllowCredentials(false);   // cookie yoxdur, token başlıqdadır
        cors.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }

    // ------------------------------------------------------------------ chains

    @Bean
    @Order(1)
    SecurityFilterChain actuatorChain(HttpSecurity http, @Value("${metrics.token:}") String metricsToken,
                                      Environment env) throws Exception {
        boolean prod = Arrays.asList(env.getActiveProfiles()).contains("prod");
        stateless(http)
                .securityMatcher("/actuator/**")
                .addFilterBefore(new MetricsTokenFilter(metricsToken, prod), AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .anyRequest().hasRole("METRICS"))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> {
                            res.setHeader("WWW-Authenticate", "Bearer realm=\"metrics\"");
                            res.sendError(401);
                        })
                        .accessDeniedHandler((req, res, ex) -> res.sendError(403)));
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain customerChain(HttpSecurity http, AuthenticationManager manager) throws Exception {
        api(http, Realm.CUSTOMER, manager)
                .securityMatcher("/api/customer/**")
                .authorizeHttpRequests(a -> asyncAndPreflight(a)
                        .requestMatchers(HttpMethod.POST, "/api/customer/login", "/api/customer/register").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/customer/password/forgot", "/api/customer/password/reset").permitAll()
                        .anyRequest().hasRole("CUSTOMER"));
        return http.build();
    }

    @Bean
    @Order(3)
    SecurityFilterChain driverChain(HttpSecurity http, AuthenticationManager manager) throws Exception {
        api(http, Realm.DRIVER, manager)
                .securityMatcher("/api/driver/**")
                .authorizeHttpRequests(a -> asyncAndPreflight(a)
                        .requestMatchers(HttpMethod.POST, "/api/driver/login").permitAll()
                        .anyRequest().hasRole("DRIVER"));
        return http.build();
    }

    @Bean
    @Order(4)
    SecurityFilterChain staffChain(HttpSecurity http, AuthenticationManager manager) throws Exception {
        api(http, Realm.STAFF, manager)
                .securityMatcher("/api/**")
                .authorizeHttpRequests(a -> asyncAndPreflight(a)
                        .requestMatchers(HttpMethod.POST, "/api/staff/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/site").permitAll()
                        // Ödəniş provayderinin bildirişi (imza ilə yoxlanır) və lokal sınaq səhifəsi (prod-da yoxdur)
                        .requestMatchers(HttpMethod.POST, "/api/payments/epoint/result").permitAll()
                        .requestMatchers("/api/payments/dev/**").permitAll()
                        .requestMatchers("/api/staff/me", "/api/staff/logout", "/api/staff/password", "/api/staff/2fa/**")
                                .hasRole("STAFF")
                        .requestMatchers("/api/staff/users", "/api/staff/users/**").hasRole("ADMIN")
                        .requestMatchers("/api/audit", "/api/audit/**").hasRole("ADMIN")
                        .requestMatchers("/api/site").hasRole("EDITOR")
                        .anyRequest().hasRole("DISPATCHER"));
        return http.build();
    }

    @Bean
    @Order(5)
    SecurityFilterChain fallbackChain(HttpSecurity http) throws Exception {
        stateless(http)
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/error").permitAll()
                        // springdoc yalnız SWAGGER_ENABLED=true olanda (dev) cavab verir; prod-da bu ünvanlar 404-dür
                        .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs/**").permitAll()
                        .anyRequest().denyAll());
        return http.build();
    }

    // ------------------------------------------------------------------ ortaq hissə

    /** Hamı üçün: sessiya yox, CSRF/form/basic/logout yox. */
    private HttpSecurity stateless(HttpSecurity http) throws Exception {
        return http
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(new RestAuthenticationEntryPoint(errors))
                        .accessDeniedHandler(new RestAccessDeniedHandler(errors)));
    }

    /** API zəncirləri: + token filtri, CORS, sərt təhlükəsizlik başlıqları. */
    private HttpSecurity api(HttpSecurity http, Realm realm, AuthenticationManager manager) throws Exception {
        return stateless(http)
                .authenticationManager(manager)
                .cors(c -> { })   // CorsConfigurationSource bean-i
                .addFilterBefore(new TokenAuthenticationFilter(realm, manager, trustedProxies), AnonymousAuthenticationFilter.class)
                .headers(h -> h
                        .contentTypeOptions(c -> { })
                        .frameOptions(f -> f.deny())
                        .cacheControl(c -> { })
                        // TLS nginx-də bitir (request.isSecure()=false), ona görə HSTS hər cavaba yazılır;
                        // brauzer HTTP üzərindən gələn HSTS-i onsuz da nəzərə almır.
                        .httpStrictTransportSecurity(s -> s
                                .requestMatcher(AnyRequestMatcher.INSTANCE)
                                .includeSubDomains(true)
                                .maxAgeInSeconds(31_536_000))
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "camera=(), microphone=(), geolocation=(), payment=()")));
    }

    /** SSE-nin ASYNC dispatch-ı (ilk sorğu artıq yoxlanıb), xəta səhifəsi və CORS preflight. */
    private static AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry asyncAndPreflight(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry a) {
        return a.dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();
    }
}
