package az.freight.proof;

import az.freight.entity.Assignment;
import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.Order;
import az.freight.entity.Truck;
import az.freight.enums.OrderStatus;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.live.LiveChange;
import az.freight.live.LiveFeed;
import az.freight.media.MediaFile;
import az.freight.media.MediaKind;
import az.freight.media.MediaStore;
import az.freight.repository.AssignmentRepository;
import az.freight.repository.OrderRepository;
import az.freight.repository.TruckRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Təhvil sübutu. Sürücü yükləmədə və boşaltmada şəkil çəkir (maşının o anki GPS yeri ilə), boşaltmada alıcı imzalayır
 * və ya imzalamamasının səbəbi yazılır. Müştəri öz sifarişinin, dispetçer bütün sifarişlərin sübutunu görür.
 * {@code proof.required=true} olanda sürücü sübutsuz yola çıxa və çatdırdım deyə bilməz (standart: false — GPS simulyatoru üçün).
 */
@Service
public class ProofService {

    public static final String LOADING = "LOADING";
    public static final String UNLOADING = "UNLOADING";
    static final int MAX_PHOTOS_PER_STAGE = 10;
    private static final Duration GPS_FRESH = Duration.ofMinutes(15);

    private final DeliveryPhotoRepository photos;
    private final DeliverySignatureRepository signatures;
    private final OrderRepository orders;
    private final AssignmentRepository assignments;
    private final TruckRepository trucks;
    private final MediaStore media;
    private final boolean required;

    public ProofService(DeliveryPhotoRepository photos, DeliverySignatureRepository signatures, OrderRepository orders,
                        AssignmentRepository assignments, TruckRepository trucks, MediaStore media,
                        @Value("${proof.required:false}") boolean required) {
        this.photos = photos;
        this.signatures = signatures;
        this.orders = orders;
        this.assignments = assignments;
        this.trucks = trucks;
        this.media = media;
        this.required = required;
    }

    public record PhotoDto(long id, String stage, Double lat, Double lon, Instant createdAt) { }

    /** @param signed false — alıcı imzalamayıb, səbəb refusalReason-dadır */
    public record SignatureDto(String receiverName, boolean signed, String refusalReason, String remark, Instant createdAt) { }

    public record ProofDto(List<PhotoDto> photos, SignatureDto signature) { }

    // ------------------------------------------------------------------ oxumaq

    @Transactional(readOnly = true)
    public ProofDto forStaff(long orderId) {
        requireOrder(orderId);
        return load(orderId);
    }

    @Transactional(readOnly = true)
    public ProofDto forCustomer(Customer c, long orderId) {
        requireCustomer(c, orderId);
        return load(orderId);
    }

    @Transactional(readOnly = true)
    public ProofDto forDriver(Driver d, long orderId) {
        requireDriverAny(d, orderId);
        return load(orderId);
    }

    public ResponseEntity<Resource> photoForStaff(long orderId, long photoId) {
        return media.serve(photo(orderId, photoId).getMediaId());
    }

    public ResponseEntity<Resource> photoForCustomer(Customer c, long orderId, long photoId) {
        requireCustomer(c, orderId);
        return media.serve(photo(orderId, photoId).getMediaId());
    }

    public ResponseEntity<Resource> photoForDriver(Driver d, long orderId, long photoId) {
        requireDriverAny(d, orderId);
        return media.serve(photo(orderId, photoId).getMediaId());
    }

    public ResponseEntity<Resource> signatureForStaff(long orderId) {
        return media.serve(signatureMedia(orderId));
    }

    public ResponseEntity<Resource> signatureForCustomer(Customer c, long orderId) {
        requireCustomer(c, orderId);
        return media.serve(signatureMedia(orderId));
    }

    public ResponseEntity<Resource> signatureForDriver(Driver d, long orderId) {
        requireDriverAny(d, orderId);
        return media.serve(signatureMedia(orderId));
    }

    // ------------------------------------------------------------------ sürücü yazır

    @Transactional
    public ProofDto addPhoto(Driver d, long orderId, String stage, MultipartFile image) {
        String st = stage(stage);
        Truck truck = requireCurrentDriver(d, orderId);
        Order o = requireOrder(orderId);
        requireOpen(o, st);
        long count = photos.findByOrderIdOrderByIdAsc(orderId).stream().filter(p -> st.equals(p.getStage())).count();
        if (count >= MAX_PHOTOS_PER_STAGE) {
            throw new ApiException(HttpStatus.CONFLICT, "Bir mərhələ üçün ən çox " + MAX_PHOTOS_PER_STAGE + " şəkil");
        }
        MediaFile m = media.save(MediaKind.IMAGE, image, "DRIVER:" + d.getId());
        DeliveryPhoto p = new DeliveryPhoto();
        p.setOrderId(orderId);
        p.setDriverId(d.getId());
        p.setStage(st);
        p.setMediaId(m.getId());
        boolean fresh = truck.getPositionUpdatedAt() != null && truck.getPositionUpdatedAt().isAfter(Instant.now().minus(GPS_FRESH))
                && !(truck.getLat() == 0 && truck.getLon() == 0);
        if (fresh) {
            p.setLat(truck.getLat());
            p.setLon(truck.getLon());
        }
        photos.save(p);
        changed(o, d);
        return load(orderId);
    }

    @Transactional
    public ProofDto deletePhoto(Driver d, long orderId, long photoId) {
        requireCurrentDriver(d, orderId);
        Order o = requireOrder(orderId);
        if (o.getStatus() == OrderStatus.DELIVERED || o.getStatus() == OrderStatus.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "Sifariş bağlanıb, şəkli silmək olmaz");
        }
        DeliveryPhoto p = photo(orderId, photoId);
        if (!d.getId().equals(p.getDriverId())) throw new ApiException(HttpStatus.FORBIDDEN, "Yalnız öz şəklinizi silə bilərsiniz");
        photos.delete(p);
        photos.flush();
        media.delete(media.get(p.getMediaId()));
        changed(o, d);
        return load(orderId);
    }

    /** Alıcının imzası (image) və ya imzalamamasının səbəbi (refusalReason). Yenidən göndərilsə əvvəlkini əvəz edir. */
    @Transactional
    public ProofDto sign(Driver d, long orderId, String receiverName, MultipartFile image, String refusalReason, String remark) {
        requireCurrentDriver(d, orderId);
        Order o = requireOrder(orderId);
        if (o.getStatus() != OrderStatus.IN_TRANSIT) {
            throw new ApiException(HttpStatus.CONFLICT, "İmza yalnız yük yolda olanda (təhvil anında) alınır");
        }
        String name = trim(receiverName, 150);
        if (name == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Alıcının adını yazın");
        String reason = trim(refusalReason, 500);
        boolean hasImage = image != null && !image.isEmpty();
        if (hasImage == (reason != null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Ya imza, ya da imzalamamasının səbəbi olmalıdır");
        }
        DeliverySignature s = signatures.findById(orderId).orElse(null);
        Long oldMedia = s == null ? null : s.getMediaId();
        if (s == null) {
            s = new DeliverySignature();
            s.setOrderId(orderId);
        }
        s.setDriverId(d.getId());
        s.setReceiverName(name);
        s.setMediaId(hasImage ? media.save(MediaKind.SIGNATURE, image, "DRIVER:" + d.getId()).getId() : null);
        s.setRefusalReason(hasImage ? null : reason);
        s.setRemark(trim(remark, 1000));
        s.setCreatedAt(Instant.now());
        signatures.saveAndFlush(s);
        if (oldMedia != null) media.delete(media.get(oldMedia));
        changed(o, d);
        return load(orderId);
    }

    /**
     * Yola çıxmazdan / çatdırmazdan əvvəl ({@code proof.required=true} olanda): bu reysdə (since-dən sonra) şəkil var,
     * boşaltmada həm də imza və ya səbəb.
     */
    @Transactional(readOnly = true)
    public void requireFor(long orderId, String stage, Instant since) {
        if (!required) return;
        Instant from = since == null ? Instant.EPOCH : since;
        boolean hasPhoto = photos.findByOrderIdOrderByIdAsc(orderId).stream()
                .anyMatch(p -> stage.equals(p.getStage()) && !p.getCreatedAt().isBefore(from));
        if (!hasPhoto) {
            throw new ApiException(HttpStatus.CONFLICT, LOADING.equals(stage)
                    ? "Əvvəlcə yüklənmiş yükün şəklini çəkin" : "Əvvəlcə boşaldılmış yükün şəklini çəkin");
        }
        if (UNLOADING.equals(stage)) {
            DeliverySignature s = signatures.findById(orderId).orElse(null);
            if (s == null || s.getCreatedAt().isBefore(from)) {
                throw new ApiException(HttpStatus.CONFLICT, "Alıcının imzasını alın və ya imzalamamasının səbəbini yazın");
            }
        }
    }

    public boolean required() {
        return required;
    }

    // ------------------------------------------------------------------ köməkçilər

    private ProofDto load(long orderId) {
        List<PhotoDto> list = photos.findByOrderIdOrderByIdAsc(orderId).stream()
                .map(p -> new PhotoDto(p.getId(), p.getStage(), p.getLat(), p.getLon(), p.getCreatedAt())).toList();
        SignatureDto sig = signatures.findById(orderId)
                .map(s -> new SignatureDto(s.getReceiverName(), s.getMediaId() != null, s.getRefusalReason(), s.getRemark(), s.getCreatedAt()))
                .orElse(null);
        return new ProofDto(list, sig);
    }

    private DeliveryPhoto photo(long orderId, long photoId) {
        DeliveryPhoto p = photos.findById(photoId).orElseThrow(() -> ResourceNotFoundException.of("Şəkil", photoId));
        if (!p.getOrderId().equals(orderId)) throw ResourceNotFoundException.of("Şəkil", photoId);
        return p;
    }

    private long signatureMedia(long orderId) {
        DeliverySignature s = signatures.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("İmza", orderId));
        if (s.getMediaId() == null) throw ResourceNotFoundException.of("İmza", orderId);
        return s.getMediaId();
    }

    private Order requireOrder(long orderId) {
        return orders.findById(orderId).orElseThrow(() -> ResourceNotFoundException.of("Sifariş", orderId));
    }

    private void requireCustomer(Customer c, long orderId) {
        Order o = requireOrder(orderId);
        if (!c.getId().equals(o.getCustomerId())) throw ResourceNotFoundException.of("Sifariş", orderId);
    }

    /** Oxumaq: sürücünün maşını bu sifarişdə nə vaxtsa olub. */
    private void requireDriverAny(Driver d, long orderId) {
        if (d.getTruckId() == null || assignments.findByOrderId(orderId).stream().noneMatch(a -> a.getTruckId().equals(d.getTruckId()))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Bu reys sizin deyil");
        }
    }

    /** Yazmaq: sifarişin ən son təyinatı sürücünün maşınıdır. */
    private Truck requireCurrentDriver(Driver d, long orderId) {
        if (d.getTruckId() == null) throw new ApiException(HttpStatus.CONFLICT, "Sizə maşın bağlanmayıb");
        Assignment latest = assignments.findTopByOrderIdOrderByIdDesc(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Bu reys sizin deyil"));
        if (!latest.getTruckId().equals(d.getTruckId())) throw new ApiException(HttpStatus.FORBIDDEN, "Bu reys artıq sizin maşında deyil");
        return trucks.findById(d.getTruckId()).orElseThrow(() -> ResourceNotFoundException.of("Maşın", d.getTruckId()));
    }

    private static void requireOpen(Order o, String stage) {
        OrderStatus s = o.getStatus();
        boolean ok = LOADING.equals(stage)
                ? s == OrderStatus.TRUCK_ASSIGNED || s == OrderStatus.BREAKDOWN || s == OrderStatus.IN_TRANSIT
                : s == OrderStatus.IN_TRANSIT;
        if (!ok) {
            throw new ApiException(HttpStatus.CONFLICT, LOADING.equals(stage)
                    ? "Yükləmə şəkli yalnız reys başlamazdan əvvəl çəkilir" : "Boşaltma şəkli yalnız yük yolda olanda çəkilir");
        }
    }

    private static String stage(String s) {
        if (LOADING.equals(s) || UNLOADING.equals(s)) return s;
        throw new ApiException(HttpStatus.BAD_REQUEST, "Mərhələ LOADING və ya UNLOADING olmalıdır");
    }

    private static void changed(Order o, Driver d) {
        LiveFeed.record(new LiveChange("PROOF", o.getId(), o.getId(), null, o.getCustomerId(), d.getId(), "UPDATED"));
    }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
