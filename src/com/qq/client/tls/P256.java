package com.qq.client.tls;

import java.math.BigInteger;

/**
 * NIST P-256(secp256r1)上的 ECDH。
 *
 * Cloudflare 这类现代 TLS 边缘只接 ECDHE 套件,所以握手必须能算 P-256 的
 * 点乘。这里依赖 java.math.BigInteger；标准 CLDC 1.1 API 没有 java.math，
 * 只有 KEmulator/JDK 或额外提供该类的平台可用（真机 WSS 兼容性见 README）。
 * 运算本身较慢，因此内部用雅可比坐标：只在最后转仿射时做一次模逆。
 */
public final class P256 {

    private static final BigInteger P = new BigInteger(
            "ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16);
    private static final BigInteger A = P.subtract(BigInteger.valueOf(3));
    private static final BigInteger B = new BigInteger(
            "5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16);
    private static final BigInteger N = new BigInteger(
            "ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16);
    private static final BigInteger GX = new BigInteger(
            "6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16);
    private static final BigInteger GY = new BigInteger(
            "4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16);

    private static final BigInteger TWO = BigInteger.valueOf(2);
    private static final BigInteger THREE = BigInteger.valueOf(3);
    private static final BigInteger FOUR = BigInteger.valueOf(4);
    private static final BigInteger EIGHT = BigInteger.valueOf(8);

    private P256() {
    }

    public static BigInteger order() {
        return N;
    }

    public static BigInteger fieldSize() {
        return P;
    }

    public static boolean onCurve(BigInteger x, BigInteger y) {
        if (x == null || y == null) {
            return false;
        }
        if (x.signum() < 0 || x.compareTo(P) >= 0 || y.signum() < 0 || y.compareTo(P) >= 0) {
            return false;
        }
        BigInteger lhs = y.multiply(y).mod(P);
        BigInteger rhs = x.multiply(x).mod(P).multiply(x)
                .add(A.multiply(x)).add(B).mod(P);
        return lhs.equals(rhs);
    }

    /** 公钥点 = k*G(仿射) */
    public static BigInteger[] generatePublic(BigInteger k) {
        return toAffine(multiply(k, GX, GY));
    }

    /** 共享点 = k*peer(仿射);peer 必须先在曲线上 */
    public static BigInteger[] sharedPoint(BigInteger k, BigInteger[] peer) {
        if (!onCurve(peer[0], peer[1])) {
            throw new IllegalArgumentException("对端公钥不在 P-256 曲线上");
        }
        return toAffine(multiply(k, peer[0], peer[1]));
    }

    /** 任意点上的标量乘(仿射);k=0 返回 null(无穷远) */
    public static BigInteger[] scalarMult(BigInteger k, BigInteger[] pt) {
        if (k == null || k.signum() == 0) {
            return null;
        }
        return toAffine(multiply(k, pt[0], pt[1]));
    }

    /** 两个仿射点相加;null 表示无穷远 */
    public static BigInteger[] addPoints(BigInteger[] a, BigInteger[] b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        BigInteger[] ja = new BigInteger[] { a[0], a[1], BigInteger.ONE };
        BigInteger[] jb = new BigInteger[] { b[0], b[1], BigInteger.ONE };
        return toAffine(add(ja, jb));
    }

    // ---------------- 雅可比坐标 ----------------

    private static BigInteger[] infinity() {
        return new BigInteger[] { BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO };
    }

    private static BigInteger[] multiply(BigInteger k, BigInteger x, BigInteger y) {
        BigInteger[] r = infinity();
        BigInteger[] base = new BigInteger[] { x, y, BigInteger.ONE };
        int bits = k.bitLength();
        for (int i = bits - 1; i >= 0; i--) {
            r = dbl(r);
            if (k.testBit(i)) {
                r = add(r, base);
            }
        }
        return r;
    }

    private static BigInteger[] dbl(BigInteger[] p) {
        BigInteger x = p[0], y = p[1], z = p[2];
        if (z.signum() == 0 || y.signum() == 0) {
            return infinity();
        }
        BigInteger y2 = y.multiply(y).mod(P);
        BigInteger s = x.multiply(y2).multiply(FOUR).mod(P);
        BigInteger z2 = z.multiply(z).mod(P);
        BigInteger m = x.multiply(x).multiply(THREE)
                .add(A.multiply(z2).multiply(z2)).mod(P);
        BigInteger x3 = m.multiply(m).subtract(s.multiply(TWO)).mod(P);
        BigInteger y3 = m.multiply(s.subtract(x3))
                .subtract(y2.multiply(y2).multiply(EIGHT)).mod(P);
        BigInteger z3 = y.multiply(z).multiply(TWO).mod(P);
        return new BigInteger[] { x3, y3, z3 };
    }

    private static BigInteger[] add(BigInteger[] p, BigInteger[] q) {
        if (p[2].signum() == 0) {
            return q;
        }
        if (q[2].signum() == 0) {
            return p;
        }
        BigInteger z1z1 = p[2].multiply(p[2]).mod(P);
        BigInteger z2z2 = q[2].multiply(q[2]).mod(P);
        BigInteger u1 = p[0].multiply(z2z2).mod(P);
        BigInteger u2 = q[0].multiply(z1z1).mod(P);
        BigInteger s1 = p[1].multiply(q[2]).multiply(z2z2).mod(P);
        BigInteger s2 = q[1].multiply(p[2]).multiply(z1z1).mod(P);
        BigInteger h = u2.subtract(u1).mod(P);
        BigInteger r = s2.subtract(s1).mod(P);
        if (h.signum() == 0) {
            if (r.signum() == 0) {
                return dbl(p);
            }
            return infinity();
        }
        BigInteger h2 = h.multiply(h).mod(P);
        BigInteger h3 = h2.multiply(h).mod(P);
        BigInteger x3 = r.multiply(r).subtract(h3)
                .subtract(u1.multiply(h2).multiply(TWO)).mod(P);
        BigInteger y3 = r.multiply(u1.multiply(h2).subtract(x3))
                .subtract(s1.multiply(h3)).mod(P);
        BigInteger z3 = p[2].multiply(q[2]).multiply(h).mod(P);
        return new BigInteger[] { x3, y3, z3 };
    }

    private static BigInteger[] toAffine(BigInteger[] p) {
        if (p[2].signum() == 0) {
            return null;
        }
        BigInteger zi = p[2].modInverse(P);
        BigInteger zi2 = zi.multiply(zi).mod(P);
        BigInteger zi3 = zi2.multiply(zi).mod(P);
        return new BigInteger[] { p[0].multiply(zi2).mod(P), p[1].multiply(zi3).mod(P) };
    }

    // ---------------- 编解码 ----------------

    public static byte[] toBytes(BigInteger v, int len) {
        byte[] raw = v.toByteArray();
        byte[] out = new byte[len];
        if (raw.length >= len) {
            System.arraycopy(raw, raw.length - len, out, 0, len);
        } else {
            System.arraycopy(raw, 0, out, len - raw.length, raw.length);
        }
        return out;
    }

    public static BigInteger fromBytes(byte[] b, int off, int len) {
        byte[] tmp = new byte[len];
        System.arraycopy(b, off, tmp, 0, len);
        return new BigInteger(1, tmp);
    }
}
