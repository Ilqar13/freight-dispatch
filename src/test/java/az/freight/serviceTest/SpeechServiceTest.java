package az.freight.serviceTest;

import az.freight.exception.ApiException;
import az.freight.service.SpeechService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpeechServiceTest {

    private static MockMultipartFile audio(int bytes) {
        return new MockMultipartFile("audio", "voice.webm", "audio/webm", new byte[bytes]);
    }

    @Test
    void disabledWithoutUrl() {
        SpeechService s = new SpeechService("", "");
        assertThat(s.enabled()).isFalse();
        assertThatThrownBy(() -> s.transcribe("CUSTOMER:1", audio(10)))
                .isInstanceOf(ApiException.class).hasMessageContaining("qoşulmayıb");
    }

    @Test
    void rejectsEmptyAndTooLarge() {
        SpeechService s = new SpeechService("http://127.0.0.1:1", "k");
        assertThat(s.enabled()).isTrue();
        assertThatThrownBy(() -> s.transcribe("CUSTOMER:1", audio(0))).hasMessageContaining("boşdur");
        assertThatThrownBy(() -> s.transcribe("CUSTOMER:1", audio(5 * 1024 * 1024 + 1))).hasMessageContaining("böyükdür");
    }

    @Test
    void unreachableServiceIsReportedNotThrownRaw() {
        SpeechService s = new SpeechService("http://127.0.0.1:1", "k");   // heç kim dinləmir
        assertThatThrownBy(() -> s.transcribe("CUSTOMER:2", audio(100)))
                .isInstanceOf(ApiException.class).hasMessageContaining("işləmir");
    }

    @Test
    void perUserRateLimit() {
        SpeechService s = new SpeechService("http://127.0.0.1:1", "k");
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> s.transcribe("CUSTOMER:3", audio(100))).hasMessageContaining("işləmir");
        }
        assertThatThrownBy(() -> s.transcribe("CUSTOMER:3", audio(100))).hasMessageContaining("tez-tez");
        // başqa istifadəçiyə təsir etmir
        assertThatThrownBy(() -> s.transcribe("CUSTOMER:4", audio(100))).hasMessageContaining("işləmir");
    }
}
