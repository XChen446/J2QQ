package com.qq.client.tls;

/**
 * AES-GCM(NIST SP 800-38D),用于 TLS 1.3 与 AEAD 套件。
 *
 * 只支持 12 字节 nonce + 16 字节 tag(AES-128-GCM-SHA256 的固定参数)。
 * 实现参照 SP 800-38D 的 GCTR + GHASH 组合,GHASH 用逐位乘法(数据量小,
 * 先保证正确;图片/消息都不大)。
 */
public final class AesGcm {

    private final Aes aes;
    private final byte[] h = new byte[16];

    public AesGcm(byte[] key) {
        this.aes = new Aes(key);
        byte[] zero = new byte[16];
        aes.encryptBlock(zero, 0, h, 0);
    }

    /** out 长度必须 >= len + 16;out 的布局是 密文 || tag */
    public void encrypt(byte[] nonce, byte[] aad, int aadOff, int aadLen,
                        byte[] in, int inOff, int len, byte[] out, int outOff) {
        byte[] j0 = new byte[16];
        System.arraycopy(nonce, 0, j0, 0, 12);
        j0[15] = 0x01;
        ctrXor(j0, in, inOff, len, out, outOff);
        byte[] s = ghash(aad, aadOff, aadLen, out, outOff, len);
        byte[] e = new byte[16];
        aes.encryptBlock(j0, 0, e, 0);
        for (int i = 0; i < 16; i++) {
            out[outOff + len + i] = (byte) (s[i] ^ e[i]);
        }
    }

    /** 输入是 密文 || tag(共 len+16);明文写入 out 的 len 字节 */
    public boolean decrypt(byte[] nonce, byte[] aad, int aadOff, int aadLen,
                           byte[] in, int inOff, int cipherLen, byte[] out, int outOff) {
        byte[] j0 = new byte[16];
        System.arraycopy(nonce, 0, j0, 0, 12);
        j0[15] = 0x01;
        byte[] s = ghash(aad, aadOff, aadLen, in, inOff, cipherLen);
        byte[] e = new byte[16];
        aes.encryptBlock(j0, 0, e, 0);
        int diff = 0;
        for (int i = 0; i < 16; i++) {
            diff |= (s[i] ^ e[i]) ^ in[inOff + cipherLen + i];
        }
        if (diff != 0) {
            return false;
        }
        ctrXor(j0, in, inOff, cipherLen, out, outOff);
        return true;
    }

    private void ctrXor(byte[] j0, byte[] in, int inOff, int len, byte[] out, int outOff) {
        byte[] cb = new byte[16];
        System.arraycopy(j0, 0, cb, 0, 16);
        byte[] ks = new byte[16];
        int pos = 0;
        while (pos < len) {
            inc32(cb);
            aes.encryptBlock(cb, 0, ks, 0);
            int n = Math.min(16, len - pos);
            for (int i = 0; i < n; i++) {
                out[outOff + pos + i] = (byte) (in[inOff + pos + i] ^ ks[i]);
            }
            pos += n;
        }
    }

    private static void inc32(byte[] b) {
        for (int i = 15; i >= 12; i--) {
            b[i]++;
            if (b[i] != 0) {
                return;
            }
        }
    }

    /** GHASH(AAD || pad || C || pad || len(A)||len(C)) */
    private byte[] ghash(byte[] aad, int aadOff, int aadLen, byte[] ct, int ctOff, int ctLen) {
        byte[] y = new byte[16];
        int aadBlocks = (aadLen + 15) / 16;
        for (int i = 0; i < aadBlocks; i++) {
            byte[] blk = new byte[16];
            int n = Math.min(16, aadLen - i * 16);
            System.arraycopy(aad, aadOff + i * 16, blk, 0, n);
            xor(y, blk);
            y = mul(y, h);
        }
        int ctBlocks = (ctLen + 15) / 16;
        for (int i = 0; i < ctBlocks; i++) {
            byte[] blk = new byte[16];
            int n = Math.min(16, ctLen - i * 16);
            System.arraycopy(ct, ctOff + i * 16, blk, 0, n);
            xor(y, blk);
            y = mul(y, h);
        }
        byte[] lens = new byte[16];
        putLong(lens, 0, (long) aadLen * 8L);
        putLong(lens, 8, (long) ctLen * 8L);
        xor(y, lens);
        return mul(y, h);
    }

    private static void putLong(byte[] b, int off, long v) {
        for (int i = 0; i < 8; i++) {
            b[off + i] = (byte) (v >>> (56 - 8 * i));
        }
    }

    private static void xor(byte[] a, byte[] b) {
        for (int i = 0; i < 16; i++) {
            a[i] ^= b[i];
        }
    }

    /** GF(2^128) 乘法,多项式 x^128+x^7+x^2+x+1,大端位序 */
    private static byte[] mul(byte[] x, byte[] y) {
        byte[] z = new byte[16];
        byte[] v = new byte[16];
        System.arraycopy(y, 0, v, 0, 16);
        for (int i = 0; i < 128; i++) {
            int bit = (x[i >> 3] >> (7 - (i & 7))) & 1;
            if (bit != 0) {
                for (int j = 0; j < 16; j++) {
                    z[j] ^= v[j];
                }
            }
            int lsb = v[15] & 1;
            for (int j = 15; j > 0; j--) {
                v[j] = (byte) (((v[j] & 0xFF) >>> 1) | ((v[j - 1] & 1) << 7));
            }
            v[0] = (byte) ((v[0] & 0xFF) >>> 1);
            if (lsb != 0) {
                v[0] ^= (byte) 0xE1;
            }
        }
        return z;
    }
}
