package az.freight.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MediaSnifferTest {

    private static byte[] b(int... v) {
        byte[] out = new byte[16];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static byte[] s(String head) {
        byte[] out = new byte[16];
        byte[] h = head.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(h, 0, out, 0, h.length);
        return out;
    }

    @Test
    void recognisesFormatsByMagicBytes() {
        assertThat(MediaSniffer.detect(b(0xFF, 0xD8, 0xFF, 0xE0))).isEqualTo("image/jpeg");
        assertThat(MediaSniffer.detect(b(0x89, 'P', 'N', 'G'))).isEqualTo("image/png");
        assertThat(MediaSniffer.detect(s("RIFF\0\0\0\0WEBP"))).isEqualTo("image/webp");
        assertThat(MediaSniffer.detect(s("RIFF\0\0\0\0WAVE"))).isEqualTo("audio/wav");
        assertThat(MediaSniffer.detect(s("OggS"))).isEqualTo("audio/ogg");
        assertThat(MediaSniffer.detect(s("\0\0\0\u0018ftypqt  "))).isEqualTo("video/quicktime");
        assertThat(MediaSniffer.detect(s("\0\0\0\u0018ftyp3gp4"))).isEqualTo("video/3gpp");
        assertThat(MediaSniffer.detect(s("\0\0\0\u0018ftypisom"))).isEqualTo("video/mp4");
        assertThat(MediaSniffer.detect(s("<svg onload=x>"))).isNull();
        assertThat(MediaSniffer.detect(new byte[2])).isNull();
    }

    @Test
    void webmAndMp4DependOnKind() {
        byte[] webm = b(0x1A, 0x45, 0xDF, 0xA3);
        assertThat(MediaSniffer.resolve(MediaKind.VOICE, webm)).isEqualTo("audio/webm");
        assertThat(MediaSniffer.resolve(MediaKind.VIDEO, webm)).isEqualTo("video/webm");
        assertThat(MediaSniffer.resolve(MediaKind.VOICE, s("\0\0\0\u0018ftypM4A "))).isEqualTo("audio/mp4");
        assertThat(MediaKind.IMAGE.accepts(MediaSniffer.resolve(MediaKind.IMAGE, webm))).isFalse();
        assertThat(MediaKind.SIGNATURE.accepts("image/png")).isTrue();
        assertThat(MediaKind.VIDEO.maxBytes()).isEqualTo(50L * 1024 * 1024);
    }
}
