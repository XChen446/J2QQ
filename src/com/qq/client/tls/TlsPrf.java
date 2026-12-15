package com.qq.client.tls;

/**
 * TLS 1.2 的 PRF(RFC 5246 §5)。
 *
 * P_SHA256(secret, label + seed) = HMAC(secret, A(1)+seed') || HMAC(secret, A(2)+seed') || ...
 * A(0) = label+seed, A(i) = HMAC(secret, A(i-1))
 *
 * SHA-1 变体留给还在用旧套件的协议端。
 */
public final class TlsPrf {

    private TlsPrf() {
    }

    public static byte[] prf(byte[] secret, String label, byte[] seed, int outLen, boolean sha256) {
        byte[] labelBytes = ascii(label);
        byte[] labelSeed = new byte[labelBytes.length + seed.length];
        System.arraycopy(labelBytes, 0, labelSeed, 0, labelBytes.length);
        System.arraycopy(seed, 0, labelSeed, labelBytes.length, seed.length);

        byte[] out = new byte[outLen];
        int pos = 0;
        byte[] a = hmac(secret, labelSeed, sha256);
        while (pos < outLen) {
            byte[] chunk = hmac(secret, concat(a, labelSeed), sha256);
            int n = Math.min(chunk.length, outLen - pos);
            System.arraycopy(chunk, 0, out, pos, n);
            pos += n;
            a = hmac(secret, a, sha256);
        }
        return out;
    }

    /**
     * TLS 1.0/1.1 的 PRF:P_MD5(S1, label+seed) XOR P_SHA1(S2, label+seed),
     * S1/S2 是 secret 的前一半和后一半。
     */
    public static byte[] prfLegacy(byte[] secret, String label, byte[] seed, int outLen) {
        int half = (secret.length + 1) / 2;
        byte[] s1 = new byte[half];
        System.arraycopy(secret, 0, s1, 0, half);
        byte[] s2 = new byte[secret.length - half];
        System.arraycopy(secret, half, s2, 0, s2.length);
        byte[] labelBytes = ascii(label);
        byte[] labelSeed = new byte[labelBytes.length + seed.length];
        System.arraycopy(labelBytes, 0, labelSeed, 0, labelBytes.length);
        System.arraycopy(seed, 0, labelSeed, labelBytes.length, seed.length);
        byte[] p1 = pHash(s1, labelSeed, outLen, true);
        byte[] p2 = pHash(s2, labelSeed, outLen, false);
        byte[] out = new byte[outLen];
        for (int i = 0; i < outLen; i++) {
            out[i] = (byte) (p1[i] ^ p2[i]);
        }
        return out;
    }

    private static byte[] pHash(byte[] secret, byte[] seed, int outLen, boolean md5) {
        byte[] out = new byte[outLen];
        byte[] a = md5 ? Hmac.md5(secret, seed) : Hmac.sha1(secret, seed);
        int pos = 0;
        while (pos < outLen) {
            byte[] chunk = md5 ? Hmac.md5(secret, concat(a, seed)) : Hmac.sha1(secret, concat(a, seed));
            int n = Math.min(chunk.length, outLen - pos);
            System.arraycopy(chunk, 0, out, pos, n);
            pos += n;
            a = md5 ? Hmac.md5(secret, a) : Hmac.sha1(secret, a);
        }
        return out;
    }

    private static byte[] hmac(byte[] key, byte[] data, boolean sha256) {
        return sha256 ? Hmac.sha256(key, data) : Hmac.sha1(key, data);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static byte[] ascii(String s) {
        byte[] r = new byte[s.length()];
        for (int i = 0; i < s.length(); i++) {
            r[i] = (byte) s.charAt(i);
        }
        return r;
    }
}
