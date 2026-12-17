package az.freight.service;

import az.freight.config.DispatchProperties;
import az.freight.client.RouteClient;
import az.freight.dto.AssignmentDto;
import az.freight.dto.Candidate;
import az.freight.dto.RouteInfo;
import az.freight.dto.TruckDiagnosis;
import az.freight.dto.TransferRequest;
import az.freight.entity.Assignment;
import az.freight.entity.Order;
import az.freight.entity.Truck;
import az.freight.enums.OrderEventType;
import az.freight.enums.OrderStatus;
import az.freight.enums.TruckStatus;
import az.freight.event.TruckAssignedEvent;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.filter.TruckEligibility;
import az.freight.filter.TruckFilter;
import az.freight.util.GeoUtils;
import az.freight.mapper.AssignmentMapper;
import az.freight.repository.AssignmentRepository;
import az.freight.repository.OrderRepository;
import az.freight.repository.TruckRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DispatchService {

    private final TruckRepository trucks;
    private final OrderRepository orders;
    private final AssignmentRepository assignments;
    private final AssignmentMapper assignmentMapper;
    private final RouteClient routes;
    private final ScoringService scorer;
    private final List<TruckFilter> filters;
    private final TruckEligibility eligibility;
    private final DispatchProperties props;
    private final ApplicationEventPublisher events;
    private final IncidentService incidents;
    private final OrderEventService eventLog;
    private final EntityManager em;

    /** Təklif: sifariş üçün namizəd maşınlar, ən yaxşıdan başlayaraq. Heç nə dəyişmir. */
    @Transactional(readOnly = true)
    public List<Candidate> preview(Long orderId) {
        Order order = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        return rank(order);
    }

    /**
     * Hər maşın üçün bu sifarişə niyə uyğun gəlib-gəlmədiyini göstərir (tip, tutum, status və bütün sərt süzgəclər).
     * "Uyğun maşın tapılmadı" halında səbəbi tapmaq üçündür. Heç nə dəyişmir.
     */
    @Transactional(readOnly = true)
    public List<TruckDiagnosis> diagnose(Long orderId) {
        Order order = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        List<String> okTypes = order.getCargoType().truckTypeNames();
        List<TruckDiagnosis> out = new ArrayList<>();
        for (Truck t : trucks.findAll()) {
            List<String> problems = new ArrayList<>();
            if (t.getStatus() != TruckStatus.FREE) {
                problems.add("Status boş deyil (" + t.getStatus() + ")");
            }
            if (!okTypes.contains(t.getType().name())) {
                problems.add("Maşın tipi (" + t.getType() + ") bu yükə uyğun deyil. Lazım olan: " + String.join(", ", okTypes));
            }
            if (t.getCapacityTons() < order.getTons()) {
                problems.add("Tutum kifayət deyil (" + t.getCapacityTons() + " t < " + order.getTons() + " t)");
            }
            for (TruckFilter f : filters) {
                f.reject(t, order).ifPresent(problems::add);
            }
            out.add(new TruckDiagnosis(t.getId(), t.getPlate(), t.getType().name(), t.getCapacityTons(),
                    t.getStatus().name(), problems.isEmpty(), problems));
        }
        out.sort(Comparator.comparing((TruckDiagnosis d) -> !d.isSuitable()).thenComparing(d -> d.getPlate()));
        return out;
    }

    /**
     * Təyinat: truckId verilməyibsə ən yaxşı namizəd seçilir (operator isə istənilən namizədi seçə bilər).
     * Namizədlər kilidsiz sıralanır (marşrut hesabı uzun çəkə bilər), kilid yalnız seçimdən sonra, qısa müddətə alınır.
     */
    @Transactional
    public AssignmentDto assign(Long orderId, Long truckId, String user) {
        Order order = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        ensureOpen(order);

        List<Candidate> ranked = rank(order);
        if (ranked.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Uyğun maşın tapılmadı, sifariş operatora yönləndirilməlidir");
        }
        Candidate chosen = truckId == null
                ? ranked.get(0)
                : ranked.stream().filter(c -> c.getTruckId().equals(truckId)).findFirst()
                        .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Seçilən maşın bu sifariş üçün uyğun deyil"));
        return book(order, chosen, truckId == null ? "AUTO" : (user == null ? "OPERATOR" : user));
    }

    /**
     * Artıq sıralanmış namizədi təyin edir (avtopilot: {@link #preview} nəticəsindən seçib). Təkrar sıralama yoxdur;
     * sifariş və maşın kilid altında yenidən yoxlanılır.
     */
    @Transactional
    public AssignmentDto assignCandidate(Long orderId, Candidate chosen, String user) {
        Order order = orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        return book(order, chosen, user == null ? "AUTO" : user);
    }

    private AssignmentDto book(Order order, Candidate chosen, String assignedBy) {
        // Kilid + təzə vəziyyət: sıralama zamanı başqası sifarişi və ya maşını götürmüş ola bilər
        lockFresh(order);
        ensureOpen(order);
        Truck truck = trucks.findById(chosen.getTruckId()).orElseThrow(() -> ResourceNotFoundException.of("Maşın", chosen.getTruckId()));
        lockFresh(truck);
        if (truck.getStatus() != TruckStatus.FREE) {
            throw new ApiException(HttpStatus.CONFLICT, "Maşın artıq başqa sifarişə təyin olunub, yenidən cəhd edin");
        }
        eligibility.requireChosen(truck, order, "Seçilən maşın bu yükə uyğun deyil");
        Assignment a = newAssignment(order, truck, new RouteInfo(chosen.getDistanceKm(), chosen.getEtaHours()),
                chosen.getCost(), chosen.getScore(), String.join("; ", chosen.getReasons()), assignedBy);
        return save(order, truck, a, OrderEventType.ASSIGNED, truck.getPlate() + " maşını təyin olundu (" + assignedBy + ")");
    }

    /**
     * Sürücü hovuzdakı sifarişi özü qəbul edir. Sifariş və maşın kilidlənir, ona görə iki sürücü
     * eyni sifarişi (və ya bir maşın iki sifarişi) eyni anda götürə bilməz.
     */
    @Transactional
    public AssignmentDto claim(Long orderId, Long truckId, String driverName) {
        Order order = orders.findForUpdate(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        if (order.getStatus() != OrderStatus.CREATED) {
            throw new ApiException(HttpStatus.CONFLICT, "Bu sifariş artıq götürülüb");
        }
        Truck truck = trucks.findForUpdate(truckId).orElseThrow(() -> ResourceNotFoundException.of("Maşın", truckId));
        if (truck.getStatus() != TruckStatus.FREE) {
            throw new ApiException(HttpStatus.CONFLICT, "Maşınınız hazırda boş deyil (aktiv reysiniz və ya texniki xidmətdə)");
        }
        // Sənədlər, sürücü vəsiqəsi, ADR və s.: hovuzdan götürəndə də avtomatik təyinatdakı qaydalar
        eligibility.requireChosen(truck, order, "Maşınınız bu yükə uyğun deyil");
        RouteInfo route = trip(truck, order, loadedLeg(order));
        Assignment a = newAssignment(order, truck, route, scorer.cost(truck, route), scorer.score(order, truck, route),
                "Sürücü özü qəbul etdi", "DRIVER:" + driverName);
        return save(order, truck, a, OrderEventType.ACCEPTED, driverName + " sifarişi qəbul etdi (" + truck.getPlate() + ")");
    }

    /**
     * Aktiv reysi başqa (boş və uyğun) maşına ötürür.
     * Köhnə maşın boşaldılır və ya outOfService = true olduqda texniki xidmətə keçirilir.
     * Sifariş yenidən TRUCK_ASSIGNED olur, yeni təyinat cədvəl sətri yaranır.
     */
    @Transactional
    public AssignmentDto transfer(Long orderId, TransferRequest body, String user) {
        if (body == null || body.getTruckId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Yeni maşın (truckId) göstərilməlidir");
        }

        Order order = orders.findForUpdate(orderId)
                .orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
        if (order.getStatus() != OrderStatus.TRUCK_ASSIGNED && order.getStatus() != OrderStatus.IN_TRANSIT) {
            throw new ApiException(HttpStatus.CONFLICT, "Yalnız aktiv reys başqa sürücüyə ötürülə bilər");
        }

        Assignment current = assignments.findTopByOrderIdOrderByIdDesc(orderId).orElse(null);
        if (current != null && current.getTruckId().equals(body.getTruckId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Yük artıq bu maşındadır");
        }

        // Maşın kilidləri həmişə id sırası ilə: iki qarşılıqlı ötürmə (A→B və B→A) bir-birini gözləyib ilişməsin
        Map<Long, Truck> locked = lockTrucksInIdOrder(body.getTruckId(), current == null ? null : current.getTruckId());
        Truck next = locked.get(body.getTruckId());
        if (next == null) throw ResourceNotFoundException.of("Maşın", body.getTruckId());
        if (next.getStatus() != TruckStatus.FREE) {
            throw new ApiException(HttpStatus.CONFLICT, "Seçilən maşın hazırda boş deyil");
        }
        eligibility.requireChosen(next, order, "Seçilən maşın bu yükə uyğun deyil");

        // Köhnə maşın: qəza/nasazlıq varsa xidmətdən çıxarılır, əks halda boşaldılır
        Truck old = current == null ? null : locked.get(current.getTruckId());
        if (old != null) {
            if (body.isOutOfService()) {
                old.setStatus(TruckStatus.MAINTENANCE);
            } else if (old.getStatus() == TruckStatus.BUSY) {
                old.setStatus(TruckStatus.FREE);
            }
        }

        RouteInfo route = trip(next, order, loadedLeg(order));

        StringBuilder reason = new StringBuilder("Yük başqa sürücüyə ötürüldü");
        if (body.getReason() != null && !body.getReason().isBlank()) {
            reason.append(": ").append(body.getReason().trim());
        }
        if (body.isOutOfService()) {
            reason.append(" (köhnə maşın texniki xidmətə keçirildi)");
        }
        Assignment a = newAssignment(order, next, route, scorer.cost(next, route), scorer.score(order, next, route),
                reason.toString(), user == null ? "DRIVER" : user);
        incidents.inheritOnTransfer(current, a, next, order);
        return save(order, next, a, OrderEventType.TRANSFERRED,
                "Reys " + next.getPlate() + " maşınına ötürüldü" + (body.getReason() == null || body.getReason().isBlank() ? "" : ": " + body.getReason().trim()));
    }

    // ------------------------------------------------------------ ortaq hissələr

    private Map<Long, Truck> lockTrucksInIdOrder(Long... ids) {
        Map<Long, Truck> out = new HashMap<>();
        java.util.Arrays.stream(ids).filter(java.util.Objects::nonNull).distinct().sorted()
                .forEach(id -> trucks.findForUpdate(id).ifPresent(t -> out.put(id, t)));
        return out;
    }

    private static void ensureOpen(Order order) {
        if (order.getStatus() != OrderStatus.CREATED) {
            throw new ApiException(HttpStatus.CONFLICT, "Sifarişə artıq maşın təyin olunub və ya sifariş bağlanıb");
        }
    }

    /** Sətri kilidləyir və bazadan təzədən oxuyur (persistence context-dəki köhnə vəziyyətə etibar etmirik). */
    private void lockFresh(Object entity) {
        em.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
    }

    /** Təyinat sətri: maşın BUSY, sifariş TRUCK_ASSIGNED olur. Hələ saxlanmır ({@link #save}). */
    private Assignment newAssignment(Order order, Truck truck, RouteInfo route, double cost, double score, String reason, String by) {
        truck.setStatus(TruckStatus.BUSY);
        order.setStatus(OrderStatus.TRUCK_ASSIGNED);
        Assignment a = new Assignment();
        a.setOrderId(order.getId());
        a.setTruckId(truck.getId());
        a.setDistanceKm(route.km());
        a.setEtaHours(route.hours());
        a.setCost(cost);
        a.setScore(score);
        a.setReason(reason);
        a.setAssignedBy(by);
        return a;
    }

    private AssignmentDto save(Order order, Truck truck, Assignment a, OrderEventType type, String message) {
        assignments.save(a);
        eventLog.log(order.getId(), type, message, a.getAssignedBy());
        events.publishEvent(new TruckAssignedEvent(order.getId(), truck.getId(), truck.getPlate(), a.getEtaHours()));
        return assignmentMapper.toDto(a);
    }

    /** Yükləmə nöqtəsindən çatdırılmaya gedən hissə (yükləmə nöqtəsi yoxdursa null). Bütün maşınlar üçün eynidir, bir dəfə hesablanır. */
    private RouteInfo loadedLeg(Order order) {
        return order.hasPickup()
                ? routes.route(order.getPickupLat(), order.getPickupLon(), order.getDestLat(), order.getDestLon())
                : null;
    }

    /** Tam yol: maşın → yükləmə → çatdırılma. Yükləmə nöqtəsi yoxdursa: maşın → çatdırılma. */
    private RouteInfo trip(Truck t, Order order, RouteInfo loadedLeg) {
        if (loadedLeg == null) {
            return routes.route(t.getLat(), t.getLon(), order.getDestLat(), order.getDestLon());
        }
        RouteInfo toLoad = routes.route(t.getLat(), t.getLon(), order.getPickupLat(), order.getPickupLon());
        return new RouteInfo(toLoad.km() + loadedLeg.km(), toLoad.hours() + loadedLeg.hours());
    }

    private List<Candidate> rank(Order order) {
        // 1) PostGIS: tip, tutum və status üzrə ən yaxın namizədlər
        // Maşın əvvəl YÜKLƏMƏ nöqtəsinə gələcək (yoxdursa birbaşa çatdırılma ünvanına), ona görə ən yaxını oradan axtarılır
        List<Truck> nearest = trucks.findNearestFree(order.getCargoType().truckTypeNames(), order.getTons(),
                order.loadLon(), order.loadLat(), Math.max(props.candidateLimit() * 5, 50));
        RouteInfo loadedLeg = loadedLeg(order);

        List<Candidate> result = new ArrayList<>();
        for (Truck t : nearest) {
            // 2) Əlavə sərt şərtlər (GPS yaşı, sonra: sürücü iş saatı, sığorta, texniki baxış...)
            boolean rejected = filters.stream().anyMatch(f -> f.reject(t, order).isPresent());
            if (rejected) continue;

            // 3) Real marşrut və 4) xal
            RouteInfo r = trip(t, order, loadedLeg);
            double waste = scorer.wasteTons(t, order);
            List<String> reasons = new ArrayList<>();
            reasons.add("Tip və tutum uyğundur");
            if (loadedLeg != null) {
                reasons.add("Yükləmə nöqtəsinə " + String.format("%.0f", GeoUtils.haversineKm(
                        t.getLat(), t.getLon(), order.getPickupLat(), order.getPickupLon())) + " km (düz xətt)");
            }
            if (waste <= 5) reasons.add("Boş tutum itkisi azdır (" + String.format("%.0f", waste) + " t)");
            reasons.add(order.isUrgent() ? "Təcili rejim: gəliş vaxtı üstün tutuldu" : "Ümumi xərc və tutum itkisi nəzərə alındı");
            result.add(new Candidate(t.getId(), t.getPlate(), t.getType().name(), t.getCapacityTons(),
                    r.km(), r.hours(), scorer.cost(t, r), scorer.score(order, t, r), reasons));
        }
        result.sort(Comparator.comparingDouble(Candidate::getScore));
        // PostGIS-dən süzgəcdən əvvəl çox namizəd götürülür (yaxın maşınlar rədd olunsa uzaqdakı uyğun maşın itməsin)
        return result.size() > props.candidateLimit() ? new ArrayList<>(result.subList(0, props.candidateLimit())) : result;
    }
}
