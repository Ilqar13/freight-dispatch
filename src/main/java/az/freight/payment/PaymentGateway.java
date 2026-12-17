package az.freight.payment;

/** Kartla ödəniş provayderi. */
public interface PaymentGateway {

    String name();

    /** Ödəniş səhifəsi yaradır; müştəri {@code url}-ə yönləndirilir. */
    Checkout start(Payment p, String description);

    record Checkout(String url, String providerRef) { }

    /**
     * Provayderin bildirişi (imzası yoxlanmış).
     *
     * @param reference   bizim ödəniş nömrəsi
     * @param success     ödəniş alınıb
     * @param amount      provayderin dediyi məbləğ (null: deməyib)
     */
    record Result(String reference, boolean success, Double amount, String providerRef, String message) { }
}
