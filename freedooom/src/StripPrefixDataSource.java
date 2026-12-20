package com.freedooom.tv;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Transparently strips disguised fake image headers (e.g. 64-byte PNG prefix before MPEG-TS or fMP4)
 * used by some streaming CDNs so Media3 ExoPlayer plays those HLS segments natively.
 */
final class StripPrefixDataSource implements DataSource {
    // Large enough to hold LE MOVIE's 2963-byte PNG wrapper plus the first media box.
    private static final int PEEK_SIZE = 8192;

    static final class Factory implements DataSource.Factory {
        private final DataSource.Factory upstreamFactory;
        Factory(DataSource.Factory upstreamFactory) {
            this.upstreamFactory = upstreamFactory;
        }
        @Override public DataSource createDataSource() {
            return new StripPrefixDataSource(upstreamFactory.createDataSource());
        }
    }

    private final DataSource upstream;
    private byte[] peekBuf;
    private int peekOffset;
    private int peekLen;
    private String overrideContentType;
    private boolean xorPayload;

    StripPrefixDataSource(DataSource upstream) {
        this.upstream = upstream;
    }

    /** Returns the byte offset of real MPEG-TS or fMP4 data after a disguised image prefix, or 0 if clean. */
    static int findMediaOffset(byte[] data, int len) {
        return StreamSniffer.findDisguisedMediaOffset(data, len);
    }

    static boolean isTsAt(byte[] data, int offset, int len) {
        return offset >= 0 && offset + 188 < len && data[offset] == 0x47 && data[offset + 188] == 0x47;
    }

    static boolean isFmp4At(byte[] data, int offset, int len) {
        int i = offset + 4;
        if (offset < 0 || i + 4 > len) return false;
        return (data[i] == 'f' && data[i + 1] == 't' && data[i + 2] == 'y' && data[i + 3] == 'p')
            || (data[i] == 's' && data[i + 1] == 't' && data[i + 2] == 'y' && data[i + 3] == 'p')
            || (data[i] == 'm' && data[i + 1] == 'o' && data[i + 2] == 'o' && data[i + 3] == 'f')
            // YaStream segments open with a segment index and are served as image/png.
            || (data[i] == 's' && data[i + 1] == 'i' && data[i + 2] == 'd' && data[i + 3] == 'x');
    }

    private boolean isImageContentType() {
        Map<String, List<String>> hdrs = upstream.getResponseHeaders();
        if (hdrs == null) return false;
        for (Map.Entry<String, List<String>> e : hdrs.entrySet()) {
            if (e.getKey() != null && "content-type".equals(e.getKey().toLowerCase(Locale.ROOT)) && e.getValue() != null) {
                for (String v : e.getValue()) {
                    if (v != null && v.toLowerCase(Locale.ROOT).startsWith("image/")) return true;
                }
            }
        }
        return false;
    }

    @Override public void addTransferListener(TransferListener transferListener) {
        upstream.addTransferListener(transferListener);
    }

    @Override public long open(DataSpec dataSpec) throws IOException {
        peekBuf = null;
        peekOffset = 0;
        peekLen = 0;
        overrideContentType = null;
        xorPayload = false;

        long length = upstream.open(dataSpec);
        // Only inspect from offset 0 (avoid disturbing mid-file byte-range seeks)
        if (dataSpec.position != 0) return length;

        byte[] buf = new byte[PEEK_SIZE];
        int total = 0;
        while (total < PEEK_SIZE) {
            int n = upstream.read(buf, total, PEEK_SIZE - total);
            if (n == C.RESULT_END_OF_INPUT) break;
            if (n > 0) total += n;
        }
        if (total == 0) return length;

        int scrambled = StreamSniffer.findScrambledPayload(buf, total, total < PEEK_SIZE);
        if (scrambled == StreamSniffer.SCRAMBLED_EMPTY) {
            // The provider serves a bare PNG where a segment was never uploaded.
            // Fail the load so the player reports it instead of decoding an image.
            throw new IOException("Segment missing from provider (empty PNG wrapper)");
        }
        if (scrambled > 0) {
            for (int i = scrambled; i < total; i++) buf[i] ^= (byte) StreamSniffer.SCRAMBLE_XOR_KEY;
            xorPayload = true;
            overrideContentType = isTsAt(buf, scrambled, total) || (buf[scrambled] == 0x47) ? "video/mp2t" : "video/mp4";
            peekBuf = buf;
            peekOffset = scrambled;
            peekLen = total;
            return length != C.LENGTH_UNSET ? Math.max(0L, length - scrambled) : length;
        }

        int skip = findMediaOffset(buf, total);
        if (skip > 0) {
            overrideContentType = isTsAt(buf, skip, total) ? "video/mp2t" : "video/mp4";
        } else if (isImageContentType()) {
            if (isTsAt(buf, 0, total)) overrideContentType = "video/mp2t";
            else if (isFmp4At(buf, 0, total)) overrideContentType = "video/mp4";
        }
        peekBuf = buf;
        peekOffset = skip;
        peekLen = total;
        if (length != C.LENGTH_UNSET && skip > 0) {
            return Math.max(0L, length - skip);
        }
        return length;
    }

    @Override public int read(byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (peekBuf != null && peekOffset < peekLen) {
            int avail = Math.min(length, peekLen - peekOffset);
            System.arraycopy(peekBuf, peekOffset, buffer, offset, avail);
            peekOffset += avail;
            if (peekOffset >= peekLen) peekBuf = null;
            return avail;
        }
        int n = upstream.read(buffer, offset, length);
        if (xorPayload && n > 0) {
            for (int i = offset; i < offset + n; i++) buffer[i] ^= (byte) StreamSniffer.SCRAMBLE_XOR_KEY;
        }
        return n;
    }

    @Override public Uri getUri() {
        return upstream.getUri();
    }

    @Override public Map<String, List<String>> getResponseHeaders() {
        Map<String, List<String>> base = upstream.getResponseHeaders();
        if (overrideContentType == null) return base;
        Map<String, List<String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : base.entrySet()) {
            if (e.getKey() != null && "content-type".equals(e.getKey().toLowerCase(Locale.ROOT))) continue;
            copy.put(e.getKey(), e.getValue());
        }
        copy.put("Content-Type", Collections.singletonList(overrideContentType));
        return copy;
    }

    @Override public void close() throws IOException {
        peekBuf = null;
        peekOffset = 0;
        peekLen = 0;
        overrideContentType = null;
        xorPayload = false;
        upstream.close();
    }
}
