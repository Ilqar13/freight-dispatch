package az.freight.payment;

/**
 * Yalnız lokal sınaq: həqiqi kart yoxdur. Müştəri backend-in sadə səhifəsinə yönləndirilir
 * ({@code /api/payments/dev/{ref}}), orada "Ödə" və ya "İmtina" basır. Prod profilində qoşulmur.
 */
public class DevGateway implements PaymentGateway {

    private final PaymentsProperties props;

    public DevGateway(PaymentsProperties props) {
        this.props = props;
    }

    @Override
    public String name() {
        return "DEV";
    }

    @Override
    public Checkout start(Payment p, String description) {
        return new Checkout(props.publicUrl() + "/api/payments/dev/" + p.getReference(), "DEV-" + p.getReference());
    }
}
