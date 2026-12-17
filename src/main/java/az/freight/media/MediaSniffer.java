package az.freight.media;

import java.nio.charset.StandardCharsets;

/** Faylın növünü ilk baytlarından tanıyır (magic bytes). Tanınmasa null. */
public final class MediaSniffer {

    private MediaSniffer() {
    }

    public static String detect(byte[] h) {
        if (h == null || h.length < 4) return null;
        if (u(h, 0) == 0xFF && u(h, 1) == 0xD8 && u(h, 2) == 0xFF) return "image/jpeg";
        if (u(h, 0) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') return "image/png";
        if (h.length >= 12 && ascii(h, 0, 4).equals("RIFF")) {
            String sub = ascii(h, 8, 4);
            if (sub.equals("WEBP")) return "image/webp";
            if (sub.equals("WAVE")) return "audio/wav";
        }
        if (u(h, 0) == 0x1A && u(h, 1) == 0x45 && u(h, 2) == 0xDF && u(h, 3) == 0xA3) return "webm";   // video və ya audio
        if (ascii(h, 0, 4).equals("OggS")) return "audio/ogg";
        if (h.length >= 12 && ascii(h, 4, 4).equals("ftyp")) {
            String brand = ascii(h, 8, 4);
            if (brand.startsWith("qt")) return "video/quicktime";
            if (brand.startsWith("3g")) return "video/3gpp";
            if (brand.startsWith("M4A")) return "audio/mp4";
            return "video/mp4";
        }
        return null;
    }

    /** Növə uyğun yekun tip: WebM/MP4 həm səs, həm video ola bilər. */
    public static String resolve(MediaKind kind, byte[] head) {
        String t = detect(head);
        if (t == null) return null;
        if (kind == MediaKind.VOICE) {
            return switch (t) {
                case "webm" -> "audio/webm";
                case "video/mp4", "audio/mp4" -> "audio/mp4";
                default -> t;
            };
        }
        if (kind == MediaKind.VIDEO && t.equals("webm")) return "video/webm";
        return t;
    }

    private static int u(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static String ascii(byte[] b, int from, int len) {
        if (b.length < from + len) return "";
        return new String(b, from, len, StandardCharsets.ISO_8859_1);
    }
}
