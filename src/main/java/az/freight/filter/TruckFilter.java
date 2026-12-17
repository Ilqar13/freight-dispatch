package az.freight.filter;

import az.freight.entity.Order;
import az.freight.entity.Truck;
import java.util.Optional;

/** Sərt şərt. Rədd səbəbini qaytarır; boşdursa maşın keçir. Yeni qayda = yeni @Component. */
public interface TruckFilter {
    Optional<String> reject(Truck truck, Order order);

    /**
     * Maşın adla seçiləndə də (sürücü özü götürür, dispetçer ötürür) yoxlanılsınmı. Sənəd, sürücü, ADR kimi
     * qaydalar həmişə; yalnız sıralama keyfiyyəti üçün olanlar (GPS təzəliyi) false qaytarır.
     */
    default boolean appliesToChosenTruck() {
        return true;
    }
}
