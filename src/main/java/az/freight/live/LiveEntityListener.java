package az.freight.live;

import az.freight.entity.Assignment;
import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.Incident;
import az.freight.entity.Order;
import az.freight.entity.OrderEvent;
import az.freight.entity.Truck;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;

/**
 * JPA dinləyicisi: izlənən entity yarananda, dəyişəndə və silinəndə {@link LiveFeed}-ə xəbər verir.
 * Göndərmə tranzaksiya uğurla bitəndən sonra olur (geri qaytarılan dəyişiklik brauzerə getmir).
 */
public class LiveEntityListener {

    @PostPersist
    void created(Object entity) {
        record(entity, "CREATED");
    }

    @PostUpdate
    void updated(Object entity) {
        record(entity, "UPDATED");
    }

    @PostRemove
    void removed(Object entity) {
        record(entity, "DELETED");
    }

    private static void record(Object e, String action) {
        LiveChange c = toChange(e, action);
        if (c != null) LiveFeed.record(c);
    }

    static LiveChange toChange(Object e, String action) {
        if (e instanceof Order o) {
            return new LiveChange("ORDER", o.getId(), o.getId(), null, o.getCustomerId(), null, action);
        }
        if (e instanceof Assignment a) {
            return new LiveChange("ASSIGNMENT", a.getId(), a.getOrderId(), a.getTruckId(), null, null, action);
        }
        if (e instanceof OrderEvent ev) {
            return new LiveChange("ORDER_EVENT", ev.getId(), ev.getOrderId(), null, null, null, action);
        }
        if (e instanceof Incident i) {
            return new LiveChange("INCIDENT", i.getId(), i.getOrderId(), i.getTruckId(), null, i.getDriverId(), action);
        }
        if (e instanceof Truck t) {
            return new LiveChange("TRUCK", t.getId(), null, t.getId(), null, null, action);
        }
        if (e instanceof Driver d) {
            return new LiveChange("DRIVER", d.getId(), null, d.getTruckId(), null, d.getId(), action);
        }
        if (e instanceof Customer c) {
            return new LiveChange("CUSTOMER", c.getId(), null, null, c.getId(), null, action);
        }
        return null;
    }
}
