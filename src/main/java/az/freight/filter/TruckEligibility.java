package az.freight.filter;

import az.freight.entity.Order;
import az.freight.entity.Truck;
import az.freight.exception.ApiException;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Maşın bu yükü daşıya bilərmi: tip/tutum + bütün sərt süzgəclər (sənədlər, sürücü, ADR, həcm, temperatur).
 * Avtomatik sıralama, sürücünün özü götürməsi, ötürmə və əvəzedici maşın EYNİ qaydanı işlədir.
 */
@Component
public class TruckEligibility {

    private final List<TruckFilter> filters;

    public TruckEligibility(List<TruckFilter> filters) {
        this.filters = filters;
    }

    public static boolean fitsTypeAndCapacity(Order order, Truck truck) {
        return order.getCargoType().truckTypeNames().contains(truck.getType().name()) && truck.getCapacityTons() >= order.getTons();
    }

    /** Sıralama üçün: bütün süzgəclər. */
    public Optional<String> reject(Truck truck, Order order) {
        for (TruckFilter f : filters) {
            Optional<String> r = f.reject(truck, order);
            if (r.isPresent()) return r;
        }
        return Optional.empty();
    }

    /**
     * Maşın adla seçiləndə (sürücü özü götürür, dispetçer ötürür / əvəzedici seçir). GPS təzəliyi kimi yalnız
     * sıralamaya aid süzgəclər burada tətbiq olunmur ({@link TruckFilter#appliesToChosenTruck()}).
     */
    public void requireChosen(Truck truck, Order order, String notSuitable) {
        if (!fitsTypeAndCapacity(order, truck)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, notSuitable);
        }
        for (TruckFilter f : filters) {
            if (!f.appliesToChosenTruck()) continue;
            Optional<String> r = f.reject(truck, order);
            if (r.isPresent()) throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, notSuitable + ": " + r.get());
        }
    }
}
