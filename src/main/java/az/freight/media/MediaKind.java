package az.freight.media;

import java.util.Set;

/**
 * Fayl növü: qəbul olunan formatlar və ən böyük ölçü. Format brauzerin dediyinə görə yox, faylın ilk baytlarına görə
 * təyin olunur (HTML/SVG kimi brauzerdə işləyə bilən fayl şəkil adı ilə yüklənə bilməz).
 */
public enum MediaKind {
    IMAGE(8L * 1024 * 1024, Set.of("image/jpeg", "image/png", "image/webp")),
    SIGNATURE(2L * 1024 * 1024, Set.of("image/png", "image/jpeg", "image/webp")),
    VIDEO(50L * 1024 * 1024, Set.of("video/mp4", "video/quicktime", "video/webm", "video/3gpp")),
    VOICE(6L * 1024 * 1024, Set.of("audio/wav", "audio/webm", "audio/ogg", "audio/mp4"));

    private final long maxBytes;
    private final Set<String> types;

    MediaKind(long maxBytes, Set<String> types) {
        this.maxBytes = maxBytes;
        this.types = types;
    }

    public long maxBytes() {
        return maxBytes;
    }

    public boolean accepts(String contentType) {
        return contentType != null && types.contains(contentType);
    }
}
