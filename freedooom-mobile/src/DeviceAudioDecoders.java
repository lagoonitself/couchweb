package com.freedooom.tv;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.util.Log;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Audio MIME types this device has a MediaCodec decoder for. NativePlayer forces a PCM AudioSink, so a
 * compressed track (DTS, TrueHD, E-AC-3...) plays only if one of these decoders handles it; passthrough
 * to the TV's audio system never happens. A BRAVIA has E-AC-3 but no DTS, so an English DTS-HD track
 * in a Hindi/Tamil/Telugu/English remux is silently skipped and the Hindi default plays.
 */
final class DeviceAudioDecoders {
    private static final String TAG = "Freedooom";
    private static volatile Set<String> types;

    private DeviceAudioDecoders() {}

    private static Set<String> types() {
        Set<String> cached = types;
        if (cached != null) return cached;
        Set<String> found = new HashSet<>();
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    String t = type.toLowerCase(Locale.ROOT);
                    if (t.startsWith("audio/")) found.add(t);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not list audio decoders; assuming every codec plays", e);
            found = Collections.emptySet();
        }
        types = found;
        Log.i(TAG, "Audio decoders on this device: " + found);
        return found;
    }

    static boolean canDecode(String mime) {
        if (mime == null || mime.isEmpty()) return true;
        Set<String> available = types();
        if (available.isEmpty()) return true;
        String base = mime.toLowerCase(Locale.ROOT);
        int semi = base.indexOf(';');
        if (semi >= 0) base = base.substring(0, semi).trim();
        if (available.contains(base)) return true;
        // ExoPlayer plays Atmos-in-E-AC-3 (JOC) on a plain E-AC-3 decoder.
        return "audio/eac3-joc".equals(base) && available.contains("audio/eac3");
    }
}
