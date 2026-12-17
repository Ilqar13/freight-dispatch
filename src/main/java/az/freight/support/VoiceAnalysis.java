package az.freight.support;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.StringJoiner;

/**
 * Səs mesajının müddəti və dalğa forması (32 sütun, 0-100). Yalnız 16-bit PCM WAV (brauzer belə göndərir);
 * başqa formatda null — interfeys düz xətt göstərir.
 */
public record VoiceAnalysis(double seconds, String peaks) {

    static final int BARS = 32;

    public static VoiceAnalysis of(byte[] wav) {
        if (wav == null || wav.length < 44) return null;
        ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        if (!ascii(wav, 0).equals("RIFF") || !ascii(wav, 8).equals("WAVE")) return null;
        int channels = 0;
        int rate = 0;
        int bits = 0;
        int dataStart = -1;
        int dataLen = 0;
        int pos = 12;
        while (pos + 8 <= wav.length) {
            String id = ascii(wav, pos);
            int len = b.getInt(pos + 4);
            if (len < 0) return null;
            int body = pos + 8;
            if (id.equals("fmt ") && body + 16 <= wav.length) {
                if (b.getShort(body) != 1) return null;   // yalnız PCM
                channels = b.getShort(body + 2);
                rate = b.getInt(body + 4);
                bits = b.getShort(body + 14);
            } else if (id.equals("data")) {
                dataStart = body;
                dataLen = Math.min(len, wav.length - body);
                break;
            }
            pos = body + len + (len & 1);
        }
        if (dataStart < 0 || channels <= 0 || rate <= 0 || bits != 16) return null;
        int frameBytes = 2 * channels;
        int frames = dataLen / frameBytes;
        if (frames == 0) return new VoiceAnalysis(0, null);
        double[] bars = new double[BARS];
        double max = 0;
        for (int bar = 0; bar < BARS; bar++) {
            int from = (int) ((long) frames * bar / BARS);
            int to = (int) ((long) frames * (bar + 1) / BARS);
            double sum = 0;
            int n = 0;
            for (int f = from; f < to; f++) {
                int s = b.getShort(dataStart + f * frameBytes);
                sum += (double) s * s;
                n++;
            }
            bars[bar] = n == 0 ? 0 : Math.sqrt(sum / n);
            max = Math.max(max, bars[bar]);
        }
        StringJoiner out = new StringJoiner(",");
        for (double v : bars) {
            long p = max <= 0 ? 8 : Math.max(8, Math.round(v / max * 100));
            out.add(String.valueOf(p));
        }
        double seconds = Math.round((double) frames / rate * 10) / 10.0;
        return new VoiceAnalysis(seconds, out.toString());
    }

    private static String ascii(byte[] b, int at) {
        return at + 4 <= b.length ? new String(b, at, 4, StandardCharsets.ISO_8859_1) : "";
    }
}
