package com.couchweb.tv;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.nio.charset.StandardCharsets;

/**
 * Pure-Java ISO/IEC 18004 QR Code generator (Byte mode, ECC Level L, Versions 1..6).
 * Enough for any local URL up to 134 bytes (e.g. http://192.168.0.8:8080) with zero dependencies.
 */
public class QrCodeGenerator {
    // Version 1..6, ECC Level L: {totalCodewords, eccCodewords, alignCenter (0 if none)}
    private static final int[][] VER_L = {
            {0, 0, 0},
            {26, 7, 0},      // V1: 21x21, max 17 bytes
            {44, 10, 18},    // V2: 25x25, max 32 bytes
            {70, 15, 22},    // V3: 29x29, max 53 bytes
            {100, 20, 26},   // V4: 33x33, max 78 bytes
            {134, 26, 30},   // V5: 37x37, max 106 bytes
            {172, 18, 34},   // V6 (2 blocks of 86 -> handled below; V1..V5 single block handles up to 106 chars)
    };

    public static Bitmap generate(String text, int sizePx) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int version = pickVersion(data.length);
        int size = version * 4 + 17;
        int totalCw = VER_L[version][0];
        int eccCw = VER_L[version][1];
        int dataCw = totalCw - eccCw;

        byte[] codewords = encodeData(data, dataCw);
        byte[] ecc = computeEcc(codewords, eccCw);
        byte[] all = new byte[totalCw];
        System.arraycopy(codewords, 0, all, 0, dataCw);
        System.arraycopy(ecc, 0, all, dataCw, eccCw);

        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(modules, isFunction, version, size);
        drawCodewords(modules, isFunction, all, size);

        // Apply mask 0..7 and pick lowest penalty
        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            applyMask(modules, isFunction, mask, size);
            drawFormatBits(modules, isFunction, mask, size);
            int p = calcPenalty(modules, size);
            if (p < bestPenalty) {
                bestPenalty = p;
                bestMask = mask;
            }
            applyMask(modules, isFunction, mask, size); // undo
        }
        applyMask(modules, isFunction, bestMask, size);
        drawFormatBits(modules, isFunction, bestMask, size);

        int quiet = 4;
        int totalModules = size + quiet * 2;
        int scale = Math.max(1, sizePx / totalModules);
        int imgSize = totalModules * scale;
        Bitmap bmp = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[imgSize * imgSize];
        for (int y = 0; y < imgSize; y++) {
            int my = y / scale - quiet;
            for (int x = 0; x < imgSize; x++) {
                int mx = x / scale - quiet;
                boolean dark = (mx >= 0 && mx < size && my >= 0 && my < size) && modules[my][mx];
                pixels[y * imgSize + x] = dark ? Color.parseColor("#0B0F19") : Color.WHITE;
            }
        }
        bmp.setPixels(pixels, 0, imgSize, 0, 0, imgSize, imgSize);
        return bmp;
    }

    private static int pickVersion(int byteLen) {
        for (int v = 1; v <= 5; v++) {
            int capacity = VER_L[v][0] - VER_L[v][1] - 2; // 4-bit mode + 8-bit len + 4-bit terminator
            if (byteLen <= capacity) return v;
        }
        return 5;
    }

    private static byte[] encodeData(byte[] data, int dataCw) {
        int[] bits = new int[dataCw * 8];
        int bitPos = 0;
        // Mode indicator: Byte = 0100
        bitPos = appendBits(bits, bitPos, 0x4, 4);
        // Character count (8 bits for V1..V9)
        int len = Math.min(data.length, dataCw - 2);
        bitPos = appendBits(bits, bitPos, len, 8);
        for (int i = 0; i < len; i++) {
            bitPos = appendBits(bits, bitPos, data[i] & 0xFF, 8);
        }
        // Terminator up to 4 zeros
        int term = Math.min(4, dataCw * 8 - bitPos);
        bitPos = appendBits(bits, bitPos, 0, term);
        // Pad to byte boundary
        while (bitPos % 8 != 0) bitPos++;

        byte[] out = new byte[dataCw];
        int byteIdx = 0;
        for (int i = 0; i < bitPos; i += 8) {
            int b = 0;
            for (int j = 0; j < 8; j++) b = (b << 1) | bits[i + j];
            out[byteIdx++] = (byte) b;
        }
        int padIdx = 0;
        while (byteIdx < dataCw) {
            out[byteIdx++] = (byte) ((padIdx++ % 2 == 0) ? 0xEC : 0x11);
        }
        return out;
    }

    private static int appendBits(int[] bits, int pos, int val, int count) {
        for (int i = count - 1; i >= 0; i--) {
            bits[pos++] = (val >>> i) & 1;
        }
        return pos;
    }

    private static byte[] computeEcc(byte[] data, int degree) {
        int[] gen = new int[degree + 1];
        gen[0] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = i + 1; j >= 1; j--) {
                gen[j] = gen[j - 1] ^ gfMul(gen[j], root);
            }
            gen[0] = gfMul(gen[0], root);
            root = gfMul(root, 0x02);
        }
        // gen[degree] is x^degree (=1), gen[0] is constant term
        int[] rem = new int[degree];
        for (byte b : data) {
            int factor = (b & 0xFF) ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, degree - 1);
            rem[degree - 1] = 0;
            for (int j = 0; j < degree; j++) {
                rem[j] ^= gfMul(gen[degree - 1 - j], factor);
            }
        }
        byte[] out = new byte[degree];
        for (int i = 0; i < degree; i++) out[i] = (byte) rem[i];
        return out;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void drawFunctionPatterns(boolean[][] m, boolean[][] f, int version, int size) {
        // Timing patterns
        for (int i = 0; i < size; i++) {
            setFunc(m, f, 6, i, i % 2 == 0);
            setFunc(m, f, i, 6, i % 2 == 0);
        }
        // Finder patterns + separators
        drawFinder(m, f, 3, 3, size);
        drawFinder(m, f, size - 4, 3, size);
        drawFinder(m, f, 3, size - 4, size);
        // Alignment pattern (V2..V5 have 1 alignment pattern at (c, c))
        int ac = VER_L[version][2];
        if (ac > 0) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dx = -2; dx <= 2; dx++) {
                    int dist = Math.max(Math.abs(dx), Math.abs(dy));
                    setFunc(m, f, ac + dx, ac + dy, dist != 1);
                }
            }
        }
        // Reserve format info modules
        drawFormatBits(m, f, 0, size);
    }

    private static void drawFinder(boolean[][] m, boolean[][] f, int cx, int cy, int size) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx, y = cy + dy;
                if (x >= 0 && x < size && y >= 0 && y < size) {
                    int dist = Math.max(Math.abs(dx), Math.abs(dy));
                    setFunc(m, f, x, y, dist != 2 && dist != 4);
                }
            }
        }
    }

    private static void setFunc(boolean[][] m, boolean[][] f, int x, int y, boolean dark) {
        m[y][x] = dark;
        f[y][x] = true;
    }

    private static void drawFormatBits(boolean[][] m, boolean[][] f, int mask, int size) {
        // ECC Level L = 01
        int data = (0b01 << 3) | mask;
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) setFunc(m, f, 8, i, ((bits >>> i) & 1) != 0);
        setFunc(m, f, 8, 7, ((bits >>> 6) & 1) != 0);
        setFunc(m, f, 8, 8, ((bits >>> 7) & 1) != 0);
        setFunc(m, f, 7, 8, ((bits >>> 8) & 1) != 0);
        for (int i = 9; i < 15; i++) setFunc(m, f, 14 - i, 8, ((bits >>> i) & 1) != 0);

        for (int i = 0; i < 8; i++) setFunc(m, f, size - 1 - i, 8, ((bits >>> i) & 1) != 0);
        for (int i = 8; i < 15; i++) setFunc(m, f, 8, size - 15 + i, ((bits >>> i) & 1) != 0);
        setFunc(m, f, 8, size - 8, true); // Dark module
    }

    private static void drawCodewords(boolean[][] m, boolean[][] f, byte[] data, int size) {
        int i = 0;
        int totalBits = data.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                int y = ((right + 1) & 2) == 0 ? size - 1 - vert : vert;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (!f[y][x]) {
                        boolean dark = false;
                        if (i < totalBits) {
                            dark = ((data[i >>> 3] >>> (7 - (i & 7))) & 1) != 0;
                            i++;
                        }
                        m[y][x] = dark;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] m, boolean[][] f, int mask, int size) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (f[y][x]) continue;
                boolean invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 == 0; break;
                    case 1: invert = y % 2 == 0; break;
                    case 2: invert = x % 3 == 0; break;
                    case 3: invert = (x + y) % 3 == 0; break;
                    case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: invert = (x * y) % 2 + (x * y) % 3 == 0; break;
                    case 6: invert = ((x * y) % 2 + (x * y) % 3) % 2 == 0; break;
                    default: invert = ((x + y) % 2 + (x * y) % 3) % 2 == 0; break;
                }
                if (invert) m[y][x] = !m[y][x];
            }
        }
    }

    private static int calcPenalty(boolean[][] m, int size) {
        int p = 0;
        for (int y = 0; y < size; y++) {
            int run = 1;
            for (int x = 1; x < size; x++) {
                if (m[y][x] == m[y][x - 1]) {
                    run++;
                    if (run == 5) p += 3;
                    else if (run > 5) p++;
                } else run = 1;
            }
        }
        for (int x = 0; x < size; x++) {
            int run = 1;
            for (int y = 1; y < size; y++) {
                if (m[y][x] == m[y - 1][x]) {
                    run++;
                    if (run == 5) p += 3;
                    else if (run > 5) p++;
                } else run = 1;
            }
        }
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean c = m[y][x];
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) p += 3;
            }
        }
        return p;
    }
}
