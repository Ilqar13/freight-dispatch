package az.freight.media;

import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

/**
 * Faylları diskdə saxlayır ({@code media.dir}, standart {@code uploads/media}), metadata isə {@code media_file} cədvəlindədir.
 * Ad təsadüfidir (istifadəçinin fayl adı heç yerdə istifadə olunmur), növ ilk baytlardan yoxlanılır.
 * Tranzaksiya geri qaytarılsa yazılmış fayl silinir.
 */
@Component
public class MediaStore {

    private static final Logger log = LoggerFactory.getLogger(MediaStore.class);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy/MM");
    private static final Map<String, String> EXT = Map.ofEntries(
            Map.entry("image/jpeg", ".jpg"), Map.entry("image/png", ".png"), Map.entry("image/webp", ".webp"),
            Map.entry("video/mp4", ".mp4"), Map.entry("video/quicktime", ".mov"), Map.entry("video/webm", ".webm"),
            Map.entry("video/3gpp", ".3gp"), Map.entry("audio/wav", ".wav"), Map.entry("audio/webm", ".weba"),
            Map.entry("audio/ogg", ".ogg"), Map.entry("audio/mp4", ".m4a"));

    private final Path root;
    private final MediaFileRepository repo;

    public MediaStore(@Value("${media.dir:uploads/media}") String dir, MediaFileRepository repo) {
        this.root = Path.of(dir).toAbsolutePath().normalize();
        this.repo = repo;
    }

    /** Yüklənmiş faylı yoxlayıb saxlayır. */
    public MediaFile save(MediaKind kind, MultipartFile file, String owner) {
        if (file == null || file.isEmpty()) throw new ApiException(HttpStatus.BAD_REQUEST, "Fayl boşdur");
        checkSize(kind, file.getSize());
        byte[] head;
        try (InputStream in = file.getInputStream()) {
            head = in.readNBytes(16);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Fayl oxunmadı");
        }
        String type = type(kind, head);
        try (InputStream in = file.getInputStream()) {
            return store(kind, type, in, file.getSize(), owner);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Artıq yaddaşda olan baytları saxlayır (məs. səs: əvvəlcə oxunub təhlil olunur). */
    public MediaFile save(MediaKind kind, byte[] bytes, String owner) {
        if (bytes == null || bytes.length == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "Fayl boşdur");
        checkSize(kind, bytes.length);
        String type = type(kind, bytes.length > 16 ? java.util.Arrays.copyOf(bytes, 16) : bytes);
        try (InputStream in = new java.io.ByteArrayInputStream(bytes)) {
            return store(kind, type, in, bytes.length, owner);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public MediaFile get(long id) {
        return repo.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Fayl", id));
    }

    public byte[] read(MediaFile m) {
        try {
            return Files.readAllBytes(path(m));
        } catch (IOException e) {
            throw ResourceNotFoundException.of("Fayl", m.getId());
        }
    }

    /** Brauzerə: tip serverin yoxladığı tipdir, keşlənir (fayl dəyişmir), video üçün Range işləyir. */
    public ResponseEntity<Resource> serve(long id) {
        MediaFile m = get(id);
        Path p = path(m);
        if (!Files.isReadable(p)) throw ResourceNotFoundException.of("Fayl", id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(m.getContentType()))
                .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(p));
    }

    /** Fayl və onun sətri (məs. sürücü şəkli sildi). Disk faylı tranzaksiya uğurla bitəndə silinir. */
    public void delete(MediaFile m) {
        Path p = path(m);
        repo.delete(m);
        afterCommit(() -> quietDelete(p));
    }

    // ------------------------------------------------------------------ daxili

    private MediaFile store(MediaKind kind, String type, InputStream in, long size, String owner) throws IOException {
        String key = LocalDate.now(ZoneOffset.UTC).format(MONTH) + "/" + UUID.randomUUID() + EXT.getOrDefault(type, "");
        Path target = root.resolve(key).normalize();
        Path dir = target.getParent();
        if (!target.startsWith(root) || dir == null) throw new IllegalStateException("Yanlış yol");
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, ".up-", ".part");
        try {
            long copied = Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            checkSize(kind, copied);
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            quietDelete(tmp);
        }
        MediaFile m = new MediaFile();
        m.setKind(kind.name());
        m.setContentType(type);
        m.setSizeBytes(size);
        m.setStorageKey(key);
        m.setOwner(owner);
        try {
            repo.save(m);
        } catch (RuntimeException e) {
            quietDelete(target);
            throw e;
        }
        onRollback(() -> quietDelete(target));
        return m;
    }

    private static String type(MediaKind kind, byte[] head) {
        String t = MediaSniffer.resolve(kind, head);
        if (!kind.accepts(t)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, switch (kind) {
                case IMAGE, SIGNATURE -> "Yalnız JPEG, PNG və ya WebP şəkil göndərmək olar";
                case VIDEO -> "Yalnız MP4, MOV, WebM və ya 3GP video göndərmək olar";
                case VOICE -> "Səs faylının formatı tanınmadı";
            });
        }
        return t;
    }

    private static void checkSize(MediaKind kind, long size) {
        if (size > kind.maxBytes()) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Fayl çox böyükdür (ən çox " + kind.maxBytes() / 1024 / 1024 + " MB)");
        }
    }

    private Path path(MediaFile m) {
        Path p = root.resolve(m.getStorageKey()).normalize();
        if (!p.startsWith(root)) throw ResourceNotFoundException.of("Fayl", m.getId());
        return p;
    }

    private static void quietDelete(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException e) {
            log.warn("Fayl silinmədi: {} ({})", p, e.getMessage());
        }
    }

    private static void onRollback(Runnable r) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) r.run();
            }
        });
    }

    private static void afterCommit(Runnable r) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            r.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                r.run();
            }
        });
    }
}
