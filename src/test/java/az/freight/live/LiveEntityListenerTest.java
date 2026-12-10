package az.freight.live;

import az.freight.entity.Assignment;
import az.freight.entity.Customer;
import az.freight.entity.Order;
import az.freight.entity.StaffSession;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LiveEntityListenerTest {

    @Test
    void orderCarriesCustomerForRoutingButNotInPayload() {
        Order o = new Order();
        o.setId(7L);
        o.setCustomerId(3L);
        LiveChange c = LiveEntityListener.toChange(o, "UPDATED");
        assertThat(c.entity()).isEqualTo("ORDER");
        assertThat(c.orderId()).isEqualTo(7L);
        assertThat(c.customerId()).isEqualTo(3L);
        assertThat(c.payload().toString()).doesNotContain("customerId");
    }

    @Test
    void assignmentPointsToOrderAndTruck() {
        Assignment a = new Assignment();
        a.setId(1L);
        a.setOrderId(7L);
        a.setTruckId(9L);
        LiveChange c = LiveEntityListener.toChange(a, "CREATED");
        assertThat(c.entity()).isEqualTo("ASSIGNMENT");
        assertThat(c.orderId()).isEqualTo(7L);
        assertThat(c.truckId()).isEqualTo(9L);
    }

    @Test
    void customerAndUntrackedEntities() {
        Customer cu = new Customer();
        cu.setId(5L);
        assertThat(LiveEntityListener.toChange(cu, "UPDATED").customerId()).isEqualTo(5L);
        assertThat(LiveEntityListener.toChange(new StaffSession(), "CREATED")).isNull();
    }
}
