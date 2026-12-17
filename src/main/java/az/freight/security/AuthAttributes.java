package az.freight.security;

/** Token başlıqları və autentifikasiyadan sonra request-ə yazılan atributlar. */
public final class AuthAttributes {

    public static final String STAFF_HEADER = "X-Staff-Token";
    public static final String CUSTOMER_HEADER = "X-Customer-Token";
    public static final String DRIVER_HEADER = "X-Driver-Token";

    /** Tarixçədə "kim etdi" kimi yazılan ad: "Ad Soyad &lt;email&gt;" ({@code @RequestAttribute(ACTOR)}). */
    public static final String ACTOR = "staffActor";

    /** Token var idi, amma etibarsız çıxdı: səbəb (AuthenticationException) — 401 mesajı üçün. */
    static final String FAILURE = "az.freight.security.failure";

    private AuthAttributes() {
    }
}
