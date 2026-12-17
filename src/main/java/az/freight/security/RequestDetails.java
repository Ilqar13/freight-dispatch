package az.freight.security;

/** Autentifikasiya cəhdinin mənbəyi — audit logu üçün (token heç vaxt). */
public record RequestDetails(String ip, String method, String path) {
}
