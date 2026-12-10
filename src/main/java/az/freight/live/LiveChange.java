package az.freight.live;

/**
 * Bir dəyişiklik: nə (entity), hansı (id) və kimə aid ola bilər (sifariş, maşın, müştəri, sürücü).
 * customerId/driverId yalnız alıcını tapmaq üçündür, brauzerə göndərilmir (bax: {@link Payload}).
 */
public record LiveChange(String entity, Long id, Long orderId, Long truckId,
                         Long customerId, Long driverId, String action) {

    /** Brauzerə gedən hissə: heç bir şəxsi məlumat yox, yalnız "bu dəyişdi, yenilə". */
    public record Payload(String entity, Long id, Long orderId, Long truckId, String action) { }

    public Payload payload() {
        return new Payload(entity, id, orderId, truckId, action);
    }

    public static LiveChange of(String entity, Long id, Long orderId, Long truckId, String action) {
        return new LiveChange(entity, id, orderId, truckId, null, null, action);
    }
}
