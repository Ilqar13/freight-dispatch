package az.freight.repository;

import az.freight.entity.Order;
import az.freight.enums.OrderStatus;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {

    /** Sürücü portalında "boş yüklər" üçün. */
    Page<Order> findByStatus(OrderStatus status, Pageable pageable);

    long countByStatus(OrderStatus status);

    /** Müştərinin öz sifarişləri. */
    Page<Order> findByCustomerId(Long customerId, Pageable pageable);

    /**
     * Sürücü portalı: son təyinatı bu maşında olan aktiv sifarişlər, bir sorğu ilə (əvvəl tarixçədəki hər təyinat
     * üçün 2 əlavə sorğu gedirdi). Yük başqa maşına ötürülübsə köhnə maşında görünmür.
     */
    @Query("""
            select o from Order o
            where o.status in :statuses
              and exists (select a.id from Assignment a
                          where a.orderId = o.id and a.truckId = :truckId
                            and a.id = (select max(a2.id) from Assignment a2 where a2.orderId = o.id))
            order by o.id desc
            """)
    java.util.List<Order> findActiveForTruck(@Param("truckId") Long truckId,
                                             @Param("statuses") java.util.Collection<az.freight.enums.OrderStatus> statuses);

    /**
     * Sürücü hovuzu: bu maşının daşıya biləcəyi gözləyən sifarişlər, yükləmə nöqtəsinə məsafəyə görə (PostGIS),
     * ən yaxından. Süzgəc və sıralama bazada: gözləyən sifariş çox olsa belə yaxın olanlar itmir.
     */
    @Query(value = """
            SELECT o.* FROM orders o
            WHERE o.status = 'CREATED'
              AND o.cargo_type IN (:cargoTypes)
              AND o.tons <= :capacity
            ORDER BY ST_DistanceSphere(
                       ST_MakePoint(COALESCE(o.pickup_lon, o.dest_lon), COALESCE(o.pickup_lat, o.dest_lat)),
                       ST_MakePoint(:lon, :lat))
            LIMIT :limit
            """, nativeQuery = true)
    java.util.List<Order> findPoolNearest(@Param("cargoTypes") java.util.Collection<String> cargoTypes,
                                          @Param("capacity") double capacity,
                                          @Param("lon") double lon,
                                          @Param("lat") double lat,
                                          @Param("limit") int limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findForUpdate(@Param("id") Long id);
}
