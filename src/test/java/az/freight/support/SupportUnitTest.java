package az.freight.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/** Səs mesajının təhlili və AI-ın qiymət cavabının oxunması. */
class SupportUnitTest {

    private static byte[] wav(int rate, short channels, short bits, int frames) {
        int bytes = frames * channels * bits / 8;
        ByteBuffer b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + bytes).put("WAVE".getBytes(StandardCharsets.US_ASCII))
                .put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort(channels).putInt(rate)
                .putInt(rate * channels * bits / 8).putShort((short) (channels * bits / 8)).putShort(bits)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(bytes);
        for (int i = 0; i < frames * channels && bits == 16; i++) b.putShort((short) (i < frames / 2 ? 9000 : 900));
        return b.array();
    }

    @Test
    void analysesPcmWav() {
        VoiceAnalysis v = VoiceAnalysis.of(wav(16000, (short) 1, (short) 16, 32000));
        assertThat(v.seconds()).isEqualTo(2.0);
        String[] peaks = v.peaks().split(",");
        assertThat(peaks).hasSize(VoiceAnalysis.BARS);
        assertThat(peaks[0]).isEqualTo("100");
        assertThat(Integer.parseInt(peaks[31])).isBetween(8, 15);
        assertThat(VoiceAnalysis.of(wav(8000, (short) 2, (short) 16, 8000)).seconds()).isEqualTo(1.0);
    }

    @Test
    void ignoresNonPcmOrBrokenAudio() {
        assertThat(VoiceAnalysis.of(null)).isNull();
        assertThat(VoiceAnalysis.of(new byte[10])).isNull();
        assertThat(VoiceAnalysis.of(wav(16000, (short) 1, (short) 8, 100))).isNull();
        byte[] webm = new byte[64];
        webm[0] = 0x1A;
        assertThat(VoiceAnalysis.of(webm)).isNull();
        assertThat(VoiceAnalysis.of(wav(16000, (short) 1, (short) 16, 0)).seconds()).isZero();
    }

    @Test
    void parsesModelVerdict() {
        SupportAsync async = new SupportAsync(null, null, null, null, null, null, null, new ObjectMapper(),
                mock(PlatformTransactionManager.class));
        SupportAsync.Verdict v = async.parse("Nəticə: {\"agreed\": true, \"price\": 350, \"confidence\": 0.9, \"note\": \"Müştəri 350-ə razılaşdı\"}");
        assertThat(v.agreed()).isTrue();
        assertThat(v.price()).isEqualTo(350);
        assertThat(v.confidence()).isEqualTo(0.9);
        assertThat(async.parse("{\"agreed\": true, \"price\": \"1 200,50 AZN\", \"confidence\": 0.5}").price()).isEqualTo(1200.50);
        assertThat(async.parse("{\"agreed\": false, \"price\": null}").price()).isNull();
        assertThat(async.parse("razılaşma yoxdur")).isNull();
        assertThat(async.parse("{bad json}")).isNull();
        assertThat(async.parse(null)).isNull();
        async.stop();
    }
}
