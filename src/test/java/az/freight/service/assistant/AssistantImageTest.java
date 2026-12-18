package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import az.freight.exception.ApiException;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class AssistantImageTest {

    private static final String PNG_B64 =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    @Test
    void acceptsRealImageAndIgnoresEmpty() {
        String url = "data:image/png;base64," + PNG_B64;
        assertThat(AssistantImage.validate(url)).isEqualTo(url);
        assertThat(AssistantImage.validate(null)).isNull();
        assertThat(AssistantImage.validate("  ")).isNull();
    }

    @Test
    void rejectsWrongTypeFakeContentAndHugeFiles() {
        // elan olunan tip baytlarla üst-üstə düşmür
        assertThatThrownBy(() -> AssistantImage.validate("data:image/jpeg;base64," + PNG_B64)).isInstanceOf(ApiException.class);
        // HTML "şəkil" adı ilə
        String html = Base64.getEncoder().encodeToString("<html><script>x</script></html>".getBytes());
        assertThatThrownBy(() -> AssistantImage.validate("data:image/png;base64," + html)).isInstanceOf(ApiException.class);
        // SVG qəbul olunmur
        assertThatThrownBy(() -> AssistantImage.validate("data:image/svg+xml;base64," + html)).isInstanceOf(ApiException.class);
        // link deyil, yalnız data URL
        assertThatThrownBy(() -> AssistantImage.validate("https://example.com/a.png")).isInstanceOf(ApiException.class);
        // 2 MB-dan böyük
        byte[] big = new byte[AssistantImage.MAX_BYTES + 10];
        big[0] = (byte) 0x89; big[1] = 'P'; big[2] = 'N'; big[3] = 'G';
        String huge = "data:image/png;base64," + Base64.getEncoder().encodeToString(big);
        assertThatThrownBy(() -> AssistantImage.validate(huge)).isInstanceOf(ApiException.class);
    }
}
