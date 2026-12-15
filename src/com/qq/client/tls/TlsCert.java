package com.qq.client.tls;

import java.io.IOException;
import java.math.BigInteger;

/**
 * 从 X.509 证书里取出 RSA 公钥。
 *
 * 只解析 DER 结构里需要的那一段(subjectPublicKeyInfo),不做链验证、不做有效期
 * 检查 —— J2ME 设备上没有根证书库,"验证"只能靠可选的指纹 pin。
 *
 * Certificate ::= SEQUENCE { tbsCertificate, signatureAlgorithm, signatureValue }
 * tbsCertificate ::= SEQUENCE { [0] version, serial, sigalg, issuer, validity,
 *                               subject, subjectPublicKeyInfo, ... }
 *
 * 游标约定:
 *   enter(tag)  读 tag+length,返回内容子游标(并前进到该元素之后)
 *   skip()      读一个完整元素(含内容)并跳过
 *   readOid()/readBitString()/readInteger()  读指定类型的原始内容
 */
public final class TlsCert {

    public static final class RsaKey {

        public BigInteger n;
        public BigInteger e;
    }

    private TlsCert() {
    }

    public static RsaKey rsaPublicKey(byte[] der) throws IOException {
        Cursor cert = new Cursor(der, 0, der.length);
        Cursor certBody = cert.enter(0x30);

        Cursor tbs = certBody.enter(0x30);
        // [0] version(可选)
        if (tbs.peekTag() == 0xA0) {
            tbs.skip();
        }
        tbs.skip(); // serialNumber
        tbs.skip(); // signature
        tbs.skip(); // issuer
        tbs.skip(); // validity
        tbs.skip(); // subject

        Cursor spki = tbs.enter(0x30);
        Cursor alg = spki.enter(0x30);
        byte[] oid = alg.readOid();
        if (!isRsaOid(oid)) {
            throw new IOException("证书公钥不是 RSA(可能是 ECDSA 证书,客户端不支持)");
        }
        byte[] bits = spki.readBitString();
        if (bits.length < 2 || bits[0] != 0) {
            throw new IOException("证书公钥 BIT STRING 格式不对");
        }
        Cursor pk = new Cursor(bits, 1, bits.length - 1);
        Cursor seq = pk.enter(0x30);
        BigInteger n = seq.readInteger();
        BigInteger e = seq.readInteger();
        RsaKey k = new RsaKey();
        k.n = n;
        k.e = e;
        return k;
    }

    /**
     * 证书有效期:返回 {notBefore, notAfter}(Unix 秒)。
     * 只读 validity 字段,不碰签名链。
     */
    public static long[] validity(byte[] der) throws IOException {
        Cursor cert = new Cursor(der, 0, der.length);
        Cursor certBody = cert.enter(0x30);
        Cursor tbs = certBody.enter(0x30);
        if (tbs.peekTag() == 0xA0) {
            tbs.skip();
        }
        tbs.skip(); // serial
        tbs.skip(); // signature
        tbs.skip(); // issuer
        Cursor val = tbs.enter(0x30);
        long nb = parseTime(val);
        long na = parseTime(val);
        return new long[] { nb, na };
    }

    private static long parseTime(Cursor c) throws IOException {
        int tag = c.peekTag();
        byte[] raw = c.readTimeBytes();
        boolean gen = tag == 0x18;
        int off = 0;
        int year;
        if (gen) {
            year = num(raw, 0, 4);
            off = 4;
        } else {
            int yy = num(raw, 0, 2);
            year = yy >= 50 ? 1900 + yy : 2000 + yy;
            off = 2;
        }
        int month = num(raw, off, 2);
        int day = num(raw, off + 2, 2);
        int hour = num(raw, off + 4, 2);
        int minute = num(raw, off + 6, 2);
        int second = num(raw, off + 8, 2);
        return daysFromCivil(year, month, day) * 86400L
                + hour * 3600L + minute * 60L + second;
    }

    private static int num(byte[] b, int off, int len) {
        int v = 0;
        for (int i = 0; i < len && off + i < b.length; i++) {
            char ch = (char) (b[off + i] & 0xFF);
            if (ch >= '0' && ch <= '9') {
                v = v * 10 + (ch - '0');
            }
        }
        return v;
    }

    /** Howard Hinnant 的 civil-from-days 逆运算,返回 1970-01-01 起的天数 */
    private static long daysFromCivil(int y, int m, int d) {
        int yy = y - (m <= 2 ? 1 : 0);
        long era = (yy >= 0 ? yy : yy - 399) / 400;
        long yoe = yy - era * 400;
        long doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    /** 取 EC 公钥(P-256,未压缩点),返回 {x, y} */
    public static BigInteger[] ecPublicKey(byte[] der) throws IOException {
        Cursor cert = new Cursor(der, 0, der.length);
        Cursor certBody = cert.enter(0x30);
        Cursor tbs = certBody.enter(0x30);
        if (tbs.peekTag() == 0xA0) {
            tbs.skip();
        }
        tbs.skip(); // serial
        tbs.skip(); // signature
        tbs.skip(); // issuer
        tbs.skip(); // validity
        tbs.skip(); // subject
        Cursor spki = tbs.enter(0x30);
        Cursor alg = spki.enter(0x30);
        byte[] oid = alg.readOid();
        if (!isEcOid(oid)) {
            throw new IOException("证书公钥不是 EC 类型");
        }
        byte[] curve = alg.readOid();
        if (!isP256Oid(curve)) {
            throw new IOException("不支持的 EC 曲线");
        }
        byte[] bits = spki.readBitString();
        if (bits.length < 2 || bits[0] != 0) {
            throw new IOException("EC 公钥 BIT STRING 格式不对");
        }
        if (bits.length != 66 || bits[1] != 0x04) {
            throw new IOException("EC 公钥不是未压缩的 P-256 点");
        }
        BigInteger x = new BigInteger(1, slice(bits, 2, 32));
        BigInteger y = new BigInteger(1, slice(bits, 34, 32));
        return new BigInteger[] { x, y };
    }

    private static byte[] slice(byte[] b, int off, int len) {
        byte[] r = new byte[len];
        System.arraycopy(b, off, r, 0, len);
        return r;
    }

    /** 1.2.840.10045.2.1 id-ecPublicKey */
    private static boolean isEcOid(byte[] oid) {
        byte[] want = { 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x02, 0x01 };
        if (oid.length != want.length) {
            return false;
        }
        for (int i = 0; i < want.length; i++) {
            if (oid[i] != want[i]) {
                return false;
            }
        }
        return true;
    }

    /** 1.2.840.10045.3.1.7 prime256v1 */
    private static boolean isP256Oid(byte[] oid) {
        byte[] want = { 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x03, 0x01, 0x07 };
        if (oid.length != want.length) {
            return false;
        }
        for (int i = 0; i < want.length; i++) {
            if (oid[i] != want[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean isRsaOid(byte[] oid) {
        // 1.2.840.113549.1.1.1
        byte[] want = { 0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7, 0x0D, 0x01, 0x01, 0x01 };
        if (oid.length != want.length) {
            return false;
        }
        for (int i = 0; i < oid.length; i++) {
            if (oid[i] != want[i]) {
                return false;
            }
        }
        return true;
    }

    /** 极简 DER 游标 */
    static final class Cursor {

        private final byte[] b;
        private int pos;
        private final int end;

        Cursor(byte[] b, int off, int len) {
            this.b = b;
            this.pos = off;
            this.end = off + len;
        }

        int peekTag() {
            return pos < end ? (b[pos] & 0xFF) : -1;
        }

        private int readByte() throws IOException {
            if (pos >= end) {
                throw new IOException("DER 被截断");
            }
            return b[pos++] & 0xFF;
        }

        private int readLen() throws IOException {
            int l = readByte();
            if (l < 0x80) {
                return l;
            }
            int n = l & 0x7F;
            if (n > 4) {
                throw new IOException("DER 长度字段过大");
            }
            int v = 0;
            for (int i = 0; i < n; i++) {
                v = (v << 8) | readByte();
            }
            return v;
        }

        private int readTag() throws IOException {
            int t = readByte();
            if ((t & 0x1F) == 0x1F) {
                throw new IOException("DER: 不支持多字节 tag");
            }
            return t;
        }

        /** 读 tag+len,返回内容子游标;位置前移到元素末尾 */
        Cursor enter(int wantTag) throws IOException {
            int t = readTag();
            if (t != wantTag) {
                throw new IOException("DER: 期望 tag 0x" + Integer.toHexString(wantTag)
                        + " 实际 0x" + Integer.toHexString(t));
            }
            int l = readLen();
            if (pos + l > end) {
                throw new IOException("DER 内容越界");
            }
            Cursor c = new Cursor(b, pos, l);
            pos += l;
            return c;
        }

        void skip() throws IOException {
            readTag();
            int l = readLen();
            if (pos + l > end) {
                throw new IOException("DER 越过边界");
            }
            pos += l;
        }

        byte[] readOid() throws IOException {
            Cursor c = enter(0x06);
            byte[] r = new byte[c.end - c.pos];
            System.arraycopy(c.b, c.pos, r, 0, r.length);
            return r;
        }

        byte[] readBitString() throws IOException {
            Cursor c = enter(0x03);
            byte[] r = new byte[c.end - c.pos];
            System.arraycopy(c.b, c.pos, r, 0, r.length);
            return r;
        }

        /** UTCTime(0x17) 或 GeneralizedTime(0x18) 的原始 ASCII 内容 */
        byte[] readTimeBytes() throws IOException {
            int t = readTag();
            if (t != 0x17 && t != 0x18) {
                throw new IOException("DER: 不是时间类型 0x" + Integer.toHexString(t));
            }
            int l = readLen();
            byte[] r = new byte[l];
            System.arraycopy(b, pos, r, 0, l);
            pos += l;
            return r;
        }

        BigInteger readInteger() throws IOException {
            Cursor c = enter(0x02);
            byte[] r = new byte[c.end - c.pos];
            System.arraycopy(c.b, c.pos, r, 0, r.length);
            return new BigInteger(1, r);
        }
    }
}
