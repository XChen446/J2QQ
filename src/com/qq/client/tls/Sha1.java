package com.qq.client.tls;

/** SHA-1。只为兼容还在用 SHA-1 套件/签名的老协议端,新东西一律 SHA-256。 */
public final class Sha1 {

    private Sha1() {
    }

    public static byte[] digest(byte[] data) {
        return digest(data, 0, data == null ? 0 : data.length);
    }

    public static byte[] digest(byte[] data, int off, int len) {
        int[] h = { 0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0 };
        int padLen = ((len + 9 + 63) / 64) * 64;
        byte[] block = new byte[padLen];
        System.arraycopy(data, off, block, 0, len);
        block[len] = (byte) 0x80;
        long bits = ((long) len) * 8L;
        for (int i = 0; i < 8; i++) {
            block[padLen - 1 - i] = (byte) (bits >>> (8 * i));
        }
        for (int i = 0; i < padLen; i += 64) {
            compress(h, block, i);
        }
        byte[] out = new byte[20];
        for (int i = 0; i < 5; i++) {
            out[i * 4] = (byte) (h[i] >>> 24);
            out[i * 4 + 1] = (byte) (h[i] >>> 16);
            out[i * 4 + 2] = (byte) (h[i] >>> 8);
            out[i * 4 + 3] = (byte) h[i];
        }
        return out;
    }

    private static int rol(int x, int n) {
        return (x << n) | (x >>> (32 - n));
    }

    private static void compress(int[] h, byte[] b, int off) {
        int[] w = new int[80];
        for (int i = 0; i < 16; i++) {
            w[i] = ((b[off + i * 4] & 0xFF) << 24)
                 | ((b[off + i * 4 + 1] & 0xFF) << 16)
                 | ((b[off + i * 4 + 2] & 0xFF) << 8)
                 | (b[off + i * 4 + 3] & 0xFF);
        }
        for (int i = 16; i < 80; i++) {
            w[i] = rol(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
        }
        int a = h[0], bb = h[1], c = h[2], d = h[3], e = h[4];
        for (int i = 0; i < 80; i++) {
            int f, k;
            if (i < 20) {
                f = (bb & c) | ((~bb) & d);
                k = 0x5A827999;
            } else if (i < 40) {
                f = bb ^ c ^ d;
                k = 0x6ED9EBA1;
            } else if (i < 60) {
                f = (bb & c) | (bb & d) | (c & d);
                k = 0x8F1BBCDC;
            } else {
                f = bb ^ c ^ d;
                k = 0xCA62C1D6;
            }
            int t = rol(a, 5) + f + e + k + w[i];
            e = d; d = c; c = rol(bb, 30); bb = a; a = t;
        }
        h[0] += a; h[1] += bb; h[2] += c; h[3] += d; h[4] += e;
    }
}
