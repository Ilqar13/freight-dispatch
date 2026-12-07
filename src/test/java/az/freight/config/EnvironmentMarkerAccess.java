package az.freight.config;

/** Testlər üçün: paket daxilindəki label() metoduna çıxış. */
public final class EnvironmentMarkerAccess {
    private EnvironmentMarkerAccess() {}

    public static String label(String[] profiles) {
        return EnvironmentMarker.label(profiles);
    }
}
