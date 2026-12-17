package az.freight.proof;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryPhotoRepository extends JpaRepository<DeliveryPhoto, Long> {

    List<DeliveryPhoto> findByOrderIdOrderByIdAsc(Long orderId);
}
