package com.qq.client.tls;

/**
 * RSA-PSS 验签(TLS 1.3 的 rsa_pss_rsae_sha256 CertificateVerify)。
 *
 * EMSA-PSS-VERIFY,hash=SHA-256,salt 长度 = 32。与 PKCS#1 v1.5 的区别在于
 * 填充是 mask 出来的,需要 MGF1。
 */
public final class Pss {

    private Pss() {
    }

    public static boolean verify(TlsCert.RsaKey key, byte[] sig, byte[] msg) {
        int modBits = key.n.bitLength();
        int k = (modBits + 7) / 8;
        byte[] s = sig;
        if (s.length != k) {
            if (s.length > k) {
                return false;
            }
            byte[] t = new byte[k];
            System.arraycopy(s, 0, t, k - s.length, s.length);
            s = t;
        }
        java.math.BigInteger si = new java.math.BigInteger(1, s);
        if (si.compareTo(key.n) >= 0) {
            return false;
        }
        java.math.BigInteger m = si.modPow(key.e, key.n);
        byte[] em = toFixed(m, k);
        return verifyEm(key, em, msg);
    }

    private static boolean verifyEm(TlsCert.RsaKey key, byte[] em, byte[] msg) {
        int modBits = key.n.bitLength();
        int emBits = modBits - 1;
        int emLen = (emBits + 7) / 8;
        if (em.length != emLen) {
            return false;
        }
        int hLen = 32;
        int saltLen = hLen;
        if (emLen < hLen + saltLen + 2) {
            return false;
        }
        if (em[emLen - 1] != (byte) 0xBC) {
            return false;
        }
        byte[] maskedDB = new byte[emLen - hLen - 1];
        System.arraycopy(em, 0, maskedDB, 0, maskedDB.length);
        byte[] h = new byte[hLen];
        System.arraycopy(em, emLen - hLen - 1, h, 0, hLen);
        int leftBits = 8 * emLen - emBits;
        if (leftBits > 0) {
            int mask = 0xFF >>> leftBits;
            if ((maskedDB[0] & ~mask) != 0) {
                return false;
            }
        }
        byte[] dbMask = mgf1(h, maskedDB.length, hLen);
        byte[] db = new byte[maskedDB.length];
        for (int i = 0; i < db.length; i++) {
            db[i] = (byte) (maskedDB[i] ^ dbMask[i]);
        }
        if (leftBits > 0) {
            int mask = 0xFF >>> leftBits;
            db[0] = (byte) (db[0] & mask);
        }
        // DB = PS(0x00...) || 0x01 || salt
        int saltStart = db.length - saltLen;
        for (int i = 0; i < saltStart - 1; i++) {
            if (db[i] != 0) {
                return false;
            }
        }
        if (db[saltStart - 1] != 1) {
            return false;
        }
        byte[] salt = new byte[saltLen];
        System.arraycopy(db, saltStart, salt, 0, saltLen);

        byte[] mHash = Sha256.digest(msg);
        byte[] mPrime = new byte[8 + hLen + saltLen];
        System.arraycopy(mHash, 0, mPrime, 8, hLen);
        System.arraycopy(salt, 0, mPrime, 8 + hLen, saltLen);
        byte[] hPrime = Sha256.digest(mPrime);
        for (int i = 0; i < hLen; i++) {
            if (hPrime[i] != h[i]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] mgf1(byte[] seed, int len, int hLen) {
        byte[] out = new byte[len];
        int pos = 0;
        for (int i = 0; pos < len; i++) {
            byte[] inp = new byte[seed.length + 4];
            System.arraycopy(seed, 0, inp, 0, seed.length);
            inp[seed.length] = (byte) (i >>> 24);
            inp[seed.length + 1] = (byte) (i >>> 16);
            inp[seed.length + 2] = (byte) (i >>> 8);
            inp[seed.length + 3] = (byte) i;
            byte[] d = Sha256.digest(inp);
            int n = Math.min(hLen, len - pos);
            System.arraycopy(d, 0, out, pos, n);
            pos += n;
        }
        return out;
    }

    private static byte[] toFixed(java.math.BigInteger v, int len) {
        byte[] raw = v.toByteArray();
        byte[] out = new byte[len];
        if (raw.length >= len) {
            System.arraycopy(raw, raw.length - len, out, 0, len);
        } else {
            System.arraycopy(raw, 0, out, len - raw.length, raw.length);
        }
        return out;
    }
}
