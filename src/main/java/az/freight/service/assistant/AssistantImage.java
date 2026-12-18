package az.freight.service.assistant;

import az.freight.exception.ApiException;
import az.freight.media.MediaSniffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Köməkçiyə göndərilən şəklin yoxlanması: yalnız JPEG/PNG/WebP, ən çox 2 MB, elan olunan tip faylın öz baytları ilə
 * üst-üstə düşməlidir (şəkil adı altında başqa fayl göndərmək olmaz). Şəkil saxlanılmır.
 */
public final class AssistantImage {

    static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Pattern DATA_URL = Pattern.compile("^data:(image/(?:jpeg|png|webp));base64,([A-Za-z0-9+/]+={0,2})$");
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    private AssistantImage() {
    }

    /** null/boş → null; düzgündürsə eyni data URL; deyilsə 400/413. */
    public static String validate(String dataUrl) {
        if (dataUrl == null || dataUrl.isBlank()) return null;
        Matcher m = DATA_URL.matcher(dataUrl.strip());
        if (!m.matches()) throw new ApiException(HttpStatus.BAD_REQUEST, "Şəkil formatı tanınmadı (JPEG, PNG və ya WebP olmalıdır)");
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(m.group(2));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Şəkil zədələnib");
        }
        if (bytes.length == 0) throw new ApiException(HttpStatus.BAD_REQUEST, "Şəkil boşdur");
        if (bytes.length > MAX_BYTES) throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Şəkil çox böyükdür (ən çox 2 MB)");
        String real = MediaSniffer.detect(Arrays.copyOf(bytes, Math.min(16, bytes.length)));
        if (real == null || !TYPES.contains(real) || !real.equals(m.group(1))) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Yalnız JPEG, PNG və ya WebP şəkil göndərmək olar");
        }
        return "data:" + real + ";base64," + m.group(2);
    }
}
