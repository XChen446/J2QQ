package com.qq.client.tls;

import java.io.IOException;
import java.math.BigInteger;

/**
 * ECDSA over P-256 验签(RFC 6979 不是必需,这里直接算 u1*G + u2*Q)。
 *
 * TLS 1.2 的 ECDHE_ECDSA 套件、TLS 1.3 的 CertificateVerify、
 * 以及证书链里 ECDSA 中间证书都要用到。
 */
public final class Ecdsa {

    private Ecdsa() {
    }

    /** derSig 是 DER 的 SEQUENCE{INTEGER r, INTEGER s}(TLS 的签名格式) */
    public static boolean verify(byte[] hash, byte[] derSig, BigInteger qx, BigInteger qy) {
        try {
            TlsCert.Cursor c = new TlsCert.Cursor(derSig, 0, derSig.length);
            TlsCert.Cursor seq = c.enter(0x30);
            BigInteger r = seq.readInteger();
            BigInteger s = seq.readInteger();
            return verify(hash, r, s, qx, qy);
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean verify(byte[] hash, BigInteger r, BigInteger s,
                                 BigInteger qx, BigInteger qy) {
        BigInteger n = P256.order();
        if (r == null || s == null || r.signum() <= 0 || r.compareTo(n) >= 0) {
            return false;
        }
        if (s.signum() <= 0 || s.compareTo(n) >= 0) {
            return false;
        }
        BigInteger e = new BigInteger(1, hash);
        int nbits = n.bitLength();
        if (e.bitLength() > nbits) {
            e = e.shiftRight(e.bitLength() - nbits);
        }
        BigInteger w = s.modInverse(n);
        BigInteger u1 = e.multiply(w).mod(n);
        BigInteger u2 = r.multiply(w).mod(n);
        BigInteger[] p1 = u1.signum() == 0 ? null : P256.generatePublic(u1);
        BigInteger[] p2 = u2.signum() == 0 ? null : P256.scalarMult(u2, new BigInteger[] { qx, qy });
        BigInteger[] sum = P256.addPoints(p1, p2);
        if (sum == null) {
            return false;
        }
        return sum[0].mod(n).equals(r);
    }
}
