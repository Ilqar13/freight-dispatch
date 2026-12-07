package az.freight.dto;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;

/** Bir maşının bu sifariş üçün niyə uyğun olduğu / olmadığı. */
@Data
@AllArgsConstructor
public class TruckDiagnosis {
    private Long truckId;
    private String plate;
    private String type;
    private double capacityTons;
    private String status;
    private boolean suitable;
    /** Uyğun deyilsə bütün rədd səbəbləri; uyğundursa boş. */
    private List<String> problems;
}
