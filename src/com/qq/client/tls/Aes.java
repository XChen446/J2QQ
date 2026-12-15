package com.qq.client.tls;

/**
 * AES-128(仅分组变换,CBC 在 TlsConnection 里拼)。
 *
 * CLDC 没有 javax.crypto,而 TLS 的 CBC 套件(AES_128_CBC_SHA256)只用 AES 本身,
 * 所以这里只需要做对 16 字节的加解密。带状态的对象复用:密钥调度一次算好。
 */
public final class Aes {

    private static final byte[] SBOX = {
        (byte) 0x63, (byte) 0x7c, (byte) 0x77, (byte) 0x7b, (byte) 0xf2, (byte) 0x6b, (byte) 0x6f, (byte) 0xc5,
        (byte) 0x30, (byte) 0x01, (byte) 0x67, (byte) 0x2b, (byte) 0xfe, (byte) 0xd7, (byte) 0xab, (byte) 0x76,
        (byte) 0xca, (byte) 0x82, (byte) 0xc9, (byte) 0x7d, (byte) 0xfa, (byte) 0x59, (byte) 0x47, (byte) 0xf0,
        (byte) 0xad, (byte) 0xd4, (byte) 0xa2, (byte) 0xaf, (byte) 0x9c, (byte) 0xa4, (byte) 0x72, (byte) 0xc0,
        (byte) 0xb7, (byte) 0xfd, (byte) 0x93, (byte) 0x26, (byte) 0x36, (byte) 0x3f, (byte) 0xf7, (byte) 0xcc,
        (byte) 0x34, (byte) 0xa5, (byte) 0xe5, (byte) 0xf1, (byte) 0x71, (byte) 0xd8, (byte) 0x31, (byte) 0x15,
        (byte) 0x04, (byte) 0xc7, (byte) 0x23, (byte) 0xc3, (byte) 0x18, (byte) 0x96, (byte) 0x05, (byte) 0x9a,
        (byte) 0x07, (byte) 0x12, (byte) 0x80, (byte) 0xe2, (byte) 0xeb, (byte) 0x27, (byte) 0xb2, (byte) 0x75,
        (byte) 0x09, (byte) 0x83, (byte) 0x2c, (byte) 0x1a, (byte) 0x1b, (byte) 0x6e, (byte) 0x5a, (byte) 0xa0,
        (byte) 0x52, (byte) 0x3b, (byte) 0xd6, (byte) 0xb3, (byte) 0x29, (byte) 0xe3, (byte) 0x2f, (byte) 0x84,
        (byte) 0x53, (byte) 0xd1, (byte) 0x00, (byte) 0xed, (byte) 0x20, (byte) 0xfc, (byte) 0xb1, (byte) 0x5b,
        (byte) 0x6a, (byte) 0xcb, (byte) 0xbe, (byte) 0x39, (byte) 0x4a, (byte) 0x4c, (byte) 0x58, (byte) 0xcf,
        (byte) 0xd0, (byte) 0xef, (byte) 0xaa, (byte) 0xfb, (byte) 0x43, (byte) 0x4d, (byte) 0x33, (byte) 0x85,
        (byte) 0x45, (byte) 0xf9, (byte) 0x02, (byte) 0x7f, (byte) 0x50, (byte) 0x3c, (byte) 0x9f, (byte) 0xa8,
        (byte) 0x51, (byte) 0xa3, (byte) 0x40, (byte) 0x8f, (byte) 0x92, (byte) 0x9d, (byte) 0x38, (byte) 0xf5,
        (byte) 0xbc, (byte) 0xb6, (byte) 0xda, (byte) 0x21, (byte) 0x10, (byte) 0xff, (byte) 0xf3, (byte) 0xd2,
        (byte) 0xcd, (byte) 0x0c, (byte) 0x13, (byte) 0xec, (byte) 0x5f, (byte) 0x97, (byte) 0x44, (byte) 0x17,
        (byte) 0xc4, (byte) 0xa7, (byte) 0x7e, (byte) 0x3d, (byte) 0x64, (byte) 0x5d, (byte) 0x19, (byte) 0x73,
        (byte) 0x60, (byte) 0x81, (byte) 0x4f, (byte) 0xdc, (byte) 0x22, (byte) 0x2a, (byte) 0x90, (byte) 0x88,
        (byte) 0x46, (byte) 0xee, (byte) 0xb8, (byte) 0x14, (byte) 0xde, (byte) 0x5e, (byte) 0x0b, (byte) 0xdb,
        (byte) 0xe0, (byte) 0x32, (byte) 0x3a, (byte) 0x0a, (byte) 0x49, (byte) 0x06, (byte) 0x24, (byte) 0x5c,
        (byte) 0xc2, (byte) 0xd3, (byte) 0xac, (byte) 0x62, (byte) 0x91, (byte) 0x95, (byte) 0xe4, (byte) 0x79,
        (byte) 0xe7, (byte) 0xc8, (byte) 0x37, (byte) 0x6d, (byte) 0x8d, (byte) 0xd5, (byte) 0x4e, (byte) 0xa9,
        (byte) 0x6c, (byte) 0x56, (byte) 0xf4, (byte) 0xea, (byte) 0x65, (byte) 0x7a, (byte) 0xae, (byte) 0x08,
        (byte) 0xba, (byte) 0x78, (byte) 0x25, (byte) 0x2e, (byte) 0x1c, (byte) 0xa6, (byte) 0xb4, (byte) 0xc6,
        (byte) 0xe8, (byte) 0xdd, (byte) 0x74, (byte) 0x1f, (byte) 0x4b, (byte) 0xbd, (byte) 0x8b, (byte) 0x8a,
        (byte) 0x70, (byte) 0x3e, (byte) 0xb5, (byte) 0x66, (byte) 0x48, (byte) 0x03, (byte) 0xf6, (byte) 0x0e,
        (byte) 0x61, (byte) 0x35, (byte) 0x57, (byte) 0xb9, (byte) 0x86, (byte) 0xc1, (byte) 0x1d, (byte) 0x9e,
        (byte) 0xe1, (byte) 0xf8, (byte) 0x98, (byte) 0x11, (byte) 0x69, (byte) 0xd9, (byte) 0x8e, (byte) 0x94,
        (byte) 0x9b, (byte) 0x1e, (byte) 0x87, (byte) 0xe9, (byte) 0xce, (byte) 0x55, (byte) 0x28, (byte) 0xdf,
        (byte) 0x8c, (byte) 0xa1, (byte) 0x89, (byte) 0x0d, (byte) 0xbf, (byte) 0xe6, (byte) 0x42, (byte) 0x68,
        (byte) 0x41, (byte) 0x99, (byte) 0x2d, (byte) 0x0f, (byte) 0xb0, (byte) 0x54, (byte) 0xbb, (byte) 0x16
    };

    private static final byte[] INV = new byte[256];

    static {
        for (int i = 0; i < 256; i++) {
            INV[SBOX[i] & 0xFF] = (byte) i;
        }
    }

    private static final int[] RCON = {
        0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36
    };

    /** 44 个字(11 轮) */
    private final int[] rk = new int[44];

    public Aes(byte[] key) {
        if (key.length != 16) {
            throw new IllegalArgumentException("AES-128 需要 16 字节密钥");
        }
        for (int i = 0; i < 4; i++) {
            rk[i] = ((key[4 * i] & 0xFF) << 24) | ((key[4 * i + 1] & 0xFF) << 16)
                  | ((key[4 * i + 2] & 0xFF) << 8) | (key[4 * i + 3] & 0xFF);
        }
        for (int i = 4; i < 44; i++) {
            int t = rk[i - 1];
            if (i % 4 == 0) {
                t = subWord(rotWord(t)) ^ (RCON[i / 4 - 1] << 24);
            }
            rk[i] = rk[i - 4] ^ t;
        }
    }

    private static int rotWord(int w) {
        return (w << 8) | (w >>> 24);
    }

    private static int subWord(int w) {
        return ((SBOX[(w >>> 24) & 0xFF] & 0xFF) << 24)
             | ((SBOX[(w >>> 16) & 0xFF] & 0xFF) << 16)
             | ((SBOX[(w >>> 8) & 0xFF] & 0xFF) << 8)
             | (SBOX[w & 0xFF] & 0xFF);
    }

    private static int xtime(int x) {
        int r = (x << 1);
        if ((r & 0x100) != 0) {
            r ^= 0x1B;
        }
        return r & 0xFF;
    }

    private static int mul(int a, int b) {
        int r = 0;
        int x = a & 0xFF;
        int y = b & 0xFF;
        while (y != 0) {
            if ((y & 1) != 0) {
                r ^= x;
            }
            x = xtime(x);
            y >>>= 1;
        }
        return r;
    }

    public void encryptBlock(byte[] in, int inOff, byte[] out, int outOff) {
        byte[] s = new byte[16];
        System.arraycopy(in, inOff, s, 0, 16);
        addRoundKey(s, 0);
        for (int round = 1; round < 10; round++) {
            subBytes(s, SBOX);
            shiftRows(s);
            mixColumns(s);
            addRoundKey(s, round);
        }
        subBytes(s, SBOX);
        shiftRows(s);
        addRoundKey(s, 10);
        System.arraycopy(s, 0, out, outOff, 16);
    }

    public void decryptBlock(byte[] in, int inOff, byte[] out, int outOff) {
        byte[] s = new byte[16];
        System.arraycopy(in, inOff, s, 0, 16);
        addRoundKey(s, 10);
        for (int round = 9; round >= 0; round--) {
            invShiftRows(s);
            subBytes(s, INV);
            addRoundKey(s, round);
            if (round > 0) {
                invMixColumns(s);
            }
        }
        System.arraycopy(s, 0, out, outOff, 16);
    }

    private void addRoundKey(byte[] s, int round) {
        for (int c = 0; c < 4; c++) {
            int k = rk[round * 4 + c];
            s[c * 4] ^= (byte) (k >>> 24);
            s[c * 4 + 1] ^= (byte) (k >>> 16);
            s[c * 4 + 2] ^= (byte) (k >>> 8);
            s[c * 4 + 3] ^= (byte) k;
        }
    }

    private static void subBytes(byte[] s, byte[] table) {
        for (int i = 0; i < 16; i++) {
            s[i] = table[s[i] & 0xFF];
        }
    }

    /** 行 r 左移 r 位;s[c*4+r] 是 (r,c) 位置 */
    private static void shiftRows(byte[] s) {
        byte t = s[1];
        s[1] = s[5];
        s[5] = s[9];
        s[9] = s[13];
        s[13] = t;

        byte t2 = s[2];
        s[2] = s[10];
        s[10] = t2;
        t2 = s[6];
        s[6] = s[14];
        s[14] = t2;

        t2 = s[3];
        s[3] = s[15];
        s[15] = s[11];
        s[11] = s[7];
        s[7] = t2;
    }

    private static void invShiftRows(byte[] s) {
        byte t = s[1];
        s[1] = s[13];
        s[13] = s[9];
        s[9] = s[5];
        s[5] = t;

        byte t2 = s[2];
        s[2] = s[10];
        s[10] = t2;
        t2 = s[6];
        s[6] = s[14];
        s[14] = t2;

        t2 = s[3];
        s[3] = s[7];
        s[7] = s[11];
        s[11] = s[15];
        s[15] = t2;
    }

    private static void mixColumns(byte[] s) {
        for (int c = 0; c < 4; c++) {
            int i = c * 4;
            int a0 = s[i] & 0xFF, a1 = s[i + 1] & 0xFF;
            int a2 = s[i + 2] & 0xFF, a3 = s[i + 3] & 0xFF;
            s[i] = (byte) (mul(a0, 2) ^ mul(a1, 3) ^ a2 ^ a3);
            s[i + 1] = (byte) (a0 ^ mul(a1, 2) ^ mul(a2, 3) ^ a3);
            s[i + 2] = (byte) (a0 ^ a1 ^ mul(a2, 2) ^ mul(a3, 3));
            s[i + 3] = (byte) (mul(a0, 3) ^ a1 ^ a2 ^ mul(a3, 2));
        }
    }

    private static void invMixColumns(byte[] s) {
        for (int c = 0; c < 4; c++) {
            int i = c * 4;
            int a0 = s[i] & 0xFF, a1 = s[i + 1] & 0xFF;
            int a2 = s[i + 2] & 0xFF, a3 = s[i + 3] & 0xFF;
            s[i] = (byte) (mul(a0, 0x0e) ^ mul(a1, 0x0b) ^ mul(a2, 0x0d) ^ mul(a3, 0x09));
            s[i + 1] = (byte) (mul(a0, 0x09) ^ mul(a1, 0x0e) ^ mul(a2, 0x0b) ^ mul(a3, 0x0d));
            s[i + 2] = (byte) (mul(a0, 0x0d) ^ mul(a1, 0x09) ^ mul(a2, 0x0e) ^ mul(a3, 0x0b));
            s[i + 3] = (byte) (mul(a0, 0x0b) ^ mul(a1, 0x0d) ^ mul(a2, 0x09) ^ mul(a3, 0x0e));
        }
    }
}
