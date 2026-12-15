package com.qq.client.tls;

/**
 * HMAC(RFC 2104)。CLDC 没有 javax.crypto,所以也只能自己写。
 *
 * 块大小 64 字节(SHA-1/SHA-256 相同)。密钥超过块长时先摘要成块长。
 */
public final class Hmac {

    private Hmac() {
    }

    public static byte[] sha256(byte[] key, byte[] data) {
        byte[] k = normalize(key, 64);
        byte[] ipad = new byte[64];
        byte[] opad = new byte[64];
        for (int i = 0; i < 64; i++) {
            ipad[i] = (byte) (k[i] ^ 0x36);
            opad[i] = (byte) (k[i] ^ 0x5c);
        }
        byte[] inner = Sha256.digest(concat(ipad, data));
        return Sha256.digest(concat(opad, inner));
    }

    public static byte[] sha1(byte[] key, byte[] data) {
        byte[] k = normalize(key, 64);
        byte[] ipad = new byte[64];
        byte[] opad = new byte[64];
        for (int i = 0; i < 64; i++) {
            ipad[i] = (byte) (k[i] ^ 0x36);
            opad[i] = (byte) (k[i] ^ 0x5c);
        }
        byte[] inner = Sha1.digest(concat(ipad, data));
        return Sha1.digest(concat(opad, inner));
    }

    public static byte[] md5(byte[] key, byte[] data) {
        byte[] k = new byte[64];
        if (key.length > 64) {
            byte[] h = Md5.digest(key);
            System.arraycopy(h, 0, k, 0, h.length);
        } else {
            System.arraycopy(key, 0, k, 0, key.length);
        }
        byte[] ipad = new byte[64];
        byte[] opad = new byte[64];
        for (int i = 0; i < 64; i++) {
            ipad[i] = (byte) (k[i] ^ 0x36);
            opad[i] = (byte) (k[i] ^ 0x5c);
        }
        byte[] inner = Md5.digest(concat(ipad, data));
        return Md5.digest(concat(opad, inner));
    }

    private static byte[] normalize(byte[] key, int blockLen) {
        byte[] k = new byte[blockLen];
        if (key.length > blockLen) {
            byte[] h = Sha256.digest(key);
            System.arraycopy(h, 0, k, 0, h.length);
        } else {
            System.arraycopy(key, 0, k, 0, key.length);
        }
        return k;
    }

    public static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }
}
