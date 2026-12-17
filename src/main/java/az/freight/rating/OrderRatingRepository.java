package az.freight.rating;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRatingRepository extends JpaRepository<OrderRating, Long> {
}
