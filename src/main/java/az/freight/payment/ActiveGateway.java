package az.freight.payment;

import java.util.Optional;

/** Qoşulmuş kart provayderi (yoxdursa boş): kartla ödəniş söndürülüb. */
public record ActiveGateway(PaymentGateway gateway) {

    public Optional<PaymentGateway> get() {
        return Optional.ofNullable(gateway);
    }
}
