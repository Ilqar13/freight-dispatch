package az.freight.serviceTest;

import az.freight.exception.ApiException;
import az.freight.service.VoiceService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VoiceServiceTest {

    @Test
    void disabledWithoutKeyOrRegion() {
        assertThat(new VoiceService("", "westeurope", "", "").enabled()).isFalse();
        assertThat(new VoiceService("k", "", "", "").enabled()).isFalse();
        VoiceService on = new VoiceService("k", "westeurope", "", "");
        assertThat(on.enabled()).isTrue();
        assertThat(on.voice()).isEqualTo("az-AZ-BanuNeural");
        assertThatThrownBy(() -> new VoiceService("", "", "", "").speak("CUSTOMER:1", "salam"))
                .isInstanceOf(ApiException.class).hasMessageContaining("qoşulmayıb");
    }

    @Test
    void emptyTextRejected() {
        VoiceService s = new VoiceService("k", "westeurope", "az-AZ-BabekNeural", "+20%");
        assertThatThrownBy(() -> s.speak("CUSTOMER:1", "  **  ")).hasMessageContaining("mətn yoxdur");
    }
}
