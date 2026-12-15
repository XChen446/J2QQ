package com.qq.client.tls;

/**
 * MD5。CLDC 没有 MessageDigest,而 TLS 1.0/1.1 的 PRF 是
 * P_MD5(S1, label+seed) XOR P_SHA1(S2, label+seed),所以必须有一个 MD5。
 *
 * 只给 TLS 1.0/1.1 的旧地址用;新版本一律 SHA-256。
 */
public final class Md5 {

    private static final int[] S = {
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21
    };

    private static final int[] K = {
        0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee,
        0xf57c0faf, 0x4787c62a, 0xa8304613, 0xfd469501,
        0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be,
        0x6b901122, 0xfd987193, 0xa679438e, 0x49b40821,
        0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa,
        0xd62f105d, 0x02441453, 0xd8a1e681, 0xe7d3fbc8,
        0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed,
        0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a,
        0xfffa3942, 0x8771f681, 0x6d9d6122, 0xfde5380c,
        0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70,
        0x289b7ec6, 0xeaa127fa, 0xd4ef3085, 0x04881d05,
        0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665,
        0xf4292244, 0x432aff97, 0xab9423a7, 0xfc93a039,
        0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
        0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1,
        0xf7537e82, 0xbd3af235, 0x2ad7d2bb, 0xeb86d391
    };

    private Md5() {
    }

    public static byte[] digest(byte[] data) {
        return digest(data, 0, data == null ? 0 : data.length);
    }

    public static byte[] digest(byte[] data, int off, int len) {
        int a0 = 0x67452301, b0 = 0xefcdab89, c0 = 0x98badcfe, d0 = 0x10325476;
        int padLen = ((len + 9 + 63) / 64) * 64;
        byte[] block = new byte[padLen];
        System.arraycopy(data, off, block, 0, len);
        block[len] = (byte) 0x80;
        long bits = ((long) len) * 8L;
        for (int i = 0; i < 8; i++) {
            block[padLen - 8 + i] = (byte) (bits >>> (8 * i));
        }
        for (int i = 0; i < padLen; i += 64) {
            int[] m = new int[16];
            for (int j = 0; j < 16; j++) {
                m[j] = (block[i + j * 4] & 0xFF)
                        | ((block[i + j * 4 + 1] & 0xFF) << 8)
                        | ((block[i + j * 4 + 2] & 0xFF) << 16)
                        | ((block[i + j * 4 + 3] & 0xFF) << 24);
            }
            int a = a0, b = b0, c = c0, d = d0;
            for (int j = 0; j < 64; j++) {
                int f, g;
                if (j < 16) {
                    f = (b & c) | ((~b) & d);
                    g = j;
                } else if (j < 32) {
                    f = (d & b) | ((~d) & c);
                    g = (5 * j + 1) & 15;
                } else if (j < 48) {
                    f = b ^ c ^ d;
                    g = (3 * j + 5) & 15;
                } else {
                    f = c ^ (b | (~d));
                    g = (7 * j) & 15;
                }
                int tmp = d;
                d = c;
                c = b;
                b = b + rotl(a + f + K[j] + m[g], S[j]);
                a = tmp;
            }
            a0 += a;
            b0 += b;
            c0 += c;
            d0 += d;
        }
        byte[] out = new byte[16];
        put(out, 0, a0);
        put(out, 4, b0);
        put(out, 8, c0);
        put(out, 12, d0);
        return out;
    }

    private static int rotl(int x, int n) {
        return (x << n) | (x >>> (32 - n));
    }

    private static void put(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >>> 8);
        b[off + 2] = (byte) (v >>> 16);
        b[off + 3] = (byte) (v >>> 24);
    }
}
