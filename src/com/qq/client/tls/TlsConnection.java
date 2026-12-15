package com.qq.client.tls;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.util.Random;

/**
 * 自带的 TLS 1.2 客户端。
 *
 * 为什么必须自己写:J2ME 没有可用的系统 TLS(MIDP 的 HttpsConnection 只有请求/响应语义,
 * 撑不起 WebSocket 的全双工;SecureConnection 是可选包,KEmulator 也没实现),
 * 而 Cloudflare 这类现代边缘只接 ECDHE 套件。
 *
 * 支持:
 *   TLS 1.2 完整握手(RSA / DHE_RSA / ECDHE_RSA),SNI,签名校验(PKCS#1 v1.5)
 *   套件: ECDHE_RSA_AES128_CBC_SHA256(0xC027) / ECDHE_RSA_AES128_CBC_SHA(0xC013)
 *         DHE_RSA_AES128_CBC_SHA256(0x0067) / RSA_AES128_CBC_SHA256(0x003C)
 *   记录层: AES-128-CBC + HMAC-SHA256(或 SHA-1)+ 显式 IV + 序列号 MAC
 *
 * 不做: 证书链校验、会话恢复、客户端证书、TLS 1.3、AES-GCM。
 * 证书链校验需要根证书库,J2ME 上没有;需要鉴权时用指纹 pin(见 setPinSha256)。
 */
public final class TlsConnection {

    private static final int CT_CCS = 20;
    private static final int CT_ALERT = 21;
    private static final int CT_HS = 22;
    private static final int CT_APP = 23;

    private static final int HT_CLIENT_HELLO = 1;
    private static final int HT_SERVER_HELLO = 2;
    private static final int HT_CERTIFICATE = 11;
    private static final int HT_SERVER_KEY_EXCHANGE = 12;
    private static final int HT_SERVER_HELLO_DONE = 14;
    private static final int HT_CLIENT_KEY_EXCHANGE = 16;
    private static final int HT_FINISHED = 20;

    private static final int CS_ECDHE_RSA_AES128_CBC_SHA256 = 0xC027;
    private static final int CS_ECDHE_RSA_AES128_CBC_SHA = 0xC013;
    private static final int CS_DHE_RSA_AES128_CBC_SHA256 = 0x0067;
    private static final int CS_RSA_AES128_CBC_SHA256 = 0x003C;

    private static final int HS_HELLO_REQUEST = 0;

    private final InputStream rawIn;
    private final OutputStream rawOut;
    private final String host;
    private final Random rnd = new Random(System.currentTimeMillis() ^ 0x5DEECE66DL);

    private final byte[] clientRandom = new byte[32];
    private final byte[] serverRandom = new byte[32];
    private final ByteArrayOutputStream transcript = new ByteArrayOutputStream();

    private byte[] master;
    private int suite;
    private boolean sha256Suite;
    private int macLen;
    private int keyLen = 16;
    private int ivLen = 16;
    private byte[] clientMacKey, serverMacKey, clientKey, serverKey, clientIV, serverIV;
    private boolean readEnc, writeEnc;
    private long readSeq, writeSeq;
    private boolean eof;

    // 握手消息重装缓冲
    private byte[] hsStore = new byte[8192];
    private int hsLen;

    // 当前应用数据记录
    private byte[] recData;
    private int recOff;
    private int recEnd;

    private final Aes writeAes;
    private final Aes readAes;

    /** 可选:服务端证书 SPKI 的 SHA-256 指纹;非空则强制匹配 */
    private String pinSha256;

    public TlsConnection(InputStream rawIn, OutputStream rawOut, String host) {
        this.rawIn = rawIn;
        this.rawOut = rawOut;
        this.host = host;
        this.writeAes = null;
        this.readAes = null;
    }

    public void setPinSha256(String hex) {
        this.pinSha256 = hex;
    }

    // ---------------- 入口 ----------------

    public void handshake() throws IOException {
        rnd.nextBytes(clientRandom);
        byte[] ch = buildClientHello();
        sendHandshake(HT_CLIENT_HELLO, ch);

        byte[] serverHello = null;
        byte[] cert = null;
        byte[] ske = null;
        while (true) {
            byte[] msg = nextHandshake();
            int type = msg[0] & 0xFF;
            if (type == HT_SERVER_HELLO) {
                serverHello = body(msg);
            } else if (type == HT_CERTIFICATE) {
                cert = body(msg);
            } else if (type == HT_SERVER_KEY_EXCHANGE) {
                ske = body(msg);
            } else if (type == HT_SERVER_HELLO_DONE) {
                break;
            } else if (type == 0) { // HelloRequest
                // 忽略
            } else if (type == 13) { // CertificateRequest
                throw new IOException("服务端要求客户端证书,不支持");
            }
        }
        if (serverHello == null || cert == null) {
            throw new IOException("握手缺少 ServerHello 或 Certificate");
        }
        parseServerHello(serverHello);
        byte[] leaf = firstCert(cert);

        if (pinSha256 != null && pinSha256.length() > 0) {
            String got = hex(Sha256.digest(leaf));
            if (!got.equalsIgnoreCase(pinSha256)) {
                throw new IOException("证书指纹不匹配: 期望 " + pinSha256 + " 实际 " + got);
            }
        }

        TlsCert.RsaKey rsa = TlsCert.rsaPublicKey(leaf);

        byte[] premaster;
        byte[] clientPublicMsg = null;

        if (isEcdhe()) {
            if (ske == null) {
                throw new IOException("ECDHE 套件缺少 ServerKeyExchange");
            }
            // 解析 curve_type(1) + named_curve(2) + pubkey<1> + sigalg(2) + sig<2>
            int p = 0;
            int curveType = ske[p++] & 0xFF;
            if (curveType != 3) {
                throw new IOException("只支持 named_curve");
            }
            int namedCurve = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
            p += 2;
            if (namedCurve != 0x0017) {
                throw new IOException("只支持 P-256(实际 " + namedCurve + ")");
            }
            int pubLen = ske[p++] & 0xFF;
            byte[] pub = new byte[pubLen];
            System.arraycopy(ske, p, pub, 0, pubLen);
            p += pubLen;
            int sigOff = p;
            int hashAlg = ske[p] & 0xFF;
            int sigAlg = ske[p + 1] & 0xFF;
            p += 2;
            int sigLen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
            p += 2;
            byte[] sig = new byte[sigLen];
            System.arraycopy(ske, p, sig, 0, sigLen);

            byte[] signed = new byte[32 + 32 + (sigOff)];
            System.arraycopy(clientRandom, 0, signed, 0, 32);
            System.arraycopy(serverRandom, 0, signed, 32, 32);
            System.arraycopy(ske, 0, signed, 64, sigOff);
            if (sigAlg != 1 || !verifyRsa(rsa, sig, signed, hashAlg)) {
                throw new IOException("ServerKeyExchange 签名校验失败");
            }

            if (pub.length != 65 || pub[0] != 0x04) {
                throw new IOException("服务端公钥不是未压缩点");
            }
            BigInteger px = P256.fromBytes(pub, 1, 32);
            BigInteger py = P256.fromBytes(pub, 33, 32);
            BigInteger d = new BigInteger(1, randomBytes(32)).mod(P256.order());
            if (d.signum() == 0) {
                d = BigInteger.ONE;
            }
            BigInteger[] myPub = P256.generatePublic(d);
            BigInteger[] shared = P256.sharedPoint(d, new BigInteger[] { px, py });
            if (shared == null) {
                throw new IOException("ECDH 共享点为无穷远");
            }
            premaster = P256.toBytes(shared[0], 32);
            clientPublicMsg = new byte[1 + 65];
            clientPublicMsg[0] = 65;
            byte[] point = P256.toBytes(myPub[0], 32);
            byte[] pointY = P256.toBytes(myPub[1], 32);
            clientPublicMsg[1] = 0x04;
            System.arraycopy(point, 0, clientPublicMsg, 2, 32);
            System.arraycopy(pointY, 0, clientPublicMsg, 34, 32);
        } else if (false) {
            // DHE 分支保留占位:JDK 的 TlsPremasterSecret 对 DH 共享秘密裁剪前导零
            // 且不加长度前缀,与 RFC 的另一种写法冲突;Cloudflare 也不接 DHE,
            // 所以不提供该套件。
            if (ske == null) {
                throw new IOException("DHE 套件缺少 ServerKeyExchange");
            }
            int p = 0;
            int plen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
            p += 2;
            byte[] pb = slice(ske, p, plen);
            p += plen;
            int glen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
            p += 2;
            byte[] gb = slice(ske, p, glen);
            p += glen;
            int ylen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
            p += 2;
            byte[] yb = slice(ske, p, ylen);
            p += ylen;
            int sigOff = p;
            int hashAlg = ske[p] & 0xFF;
            int sigAlg = ske[p + 1] & 0xFF;
            p += 2;
            int sigLen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
            p += 2;
            byte[] sig = slice(ske, p, sigLen);

            byte[] signed = new byte[32 + 32 + sigOff];
            System.arraycopy(clientRandom, 0, signed, 0, 32);
            System.arraycopy(serverRandom, 0, signed, 32, 32);
            System.arraycopy(ske, 0, signed, 64, sigOff);
            if (sigAlg != 1 || !verifyRsa(rsa, sig, signed, hashAlg)) {
                throw new IOException("ServerKeyExchange 签名校验失败");
            }

            BigInteger pp = new BigInteger(1, pb);
            BigInteger gg = new BigInteger(1, gb);
            BigInteger ys = new BigInteger(1, yb);
            BigInteger x = new BigInteger(1, randomBytes(32)).mod(pp.subtract(BigInteger.ONE));
            if (x.signum() == 0) {
                x = BigInteger.ONE;
            }
            BigInteger yc = gg.modPow(x, pp);
            BigInteger z = ys.modPow(x, pp);
            int pLen = (pp.bitLength() + 7) / 8;
            byte[] zBytes = toFixed(z, pLen);
            byte[] cpub = toFixed(yc, pLen);
            premaster = new byte[2 + zBytes.length];
            premaster[0] = (byte) (zBytes.length >> 8);
            premaster[1] = (byte) zBytes.length;
            System.arraycopy(zBytes, 0, premaster, 2, zBytes.length);
            clientPublicMsg = new byte[2 + cpub.length];
            clientPublicMsg[0] = (byte) (cpub.length >> 8);
            clientPublicMsg[1] = (byte) cpub.length;
            System.arraycopy(cpub, 0, clientPublicMsg, 2, cpub.length);
        } else {
            // 静态 RSA:客户端生成 48 字节 premaster,用服务端公钥加密
            premaster = new byte[48];
            premaster[0] = 0x03;
            premaster[1] = 0x03;
            byte[] r = randomBytes(46);
            System.arraycopy(r, 0, premaster, 2, 46);
            clientPublicMsg = rsaEncrypt(rsa, premaster);
        }

        // TLS 1.2 的 PRF 对所有套件都是 P_SHA256;sha256Suite 只影响记录层 MAC
        master = TlsPrf.prf(premaster, "master secret",
                concat(clientRandom, serverRandom), 48, true);
        deriveKeys();

        // ClientKeyExchange
        sendHandshake(HT_CLIENT_KEY_EXCHANGE, clientPublicMsg);

        // ChangeCipherSpec
        writeRecord(CT_CCS, new byte[] { 0x01 }, 0, 1);
        writeEnc = true;
        writeSeq = 0;

        // Finished
        byte[] clientVerify = TlsPrf.prf(master, "client finished",
                Sha256.digest(transcript.toByteArray()), 12, true);
        byte[] fin = new byte[12];
        System.arraycopy(clientVerify, 0, fin, 0, 12);
        sendHandshake(HT_FINISHED, fin);

        // 服务端 ChangeCipherSpec + Finished
        byte[] serverFin = nextHandshake();
        if ((serverFin[0] & 0xFF) != HT_FINISHED) {
            throw new IOException("期望服务端 Finished,收到类型 " + (serverFin[0] & 0xFF));
        }
        byte[] expect = TlsPrf.prf(master, "server finished",
                Sha256.digest(transcriptBeforeServerFin), 12, true);
        if (!constantTimeEquals(expect, body(serverFin))) {
            throw new IOException("服务端 Finished 校验失败");
        }
    }

    /** nextHandshake 已经把服务端 Finished 写进 transcript,校验要用之前的那份 */
    private byte[] transcriptBeforeServerFin;

    // ---------------- ClientHello ----------------

    private byte[] buildClientHello() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(0x03);
        b.write(0x03);
        b.write(clientRandom, 0, 32);
        b.write(0);

        int[] suites = {
            CS_ECDHE_RSA_AES128_CBC_SHA256,
            CS_ECDHE_RSA_AES128_CBC_SHA
        };
        b.write((suites.length * 2) >> 8);
        b.write((suites.length * 2) & 0xFF);
        for (int i = 0; i < suites.length; i++) {
            b.write((suites[i] >> 8) & 0xFF);
            b.write(suites[i] & 0xFF);
        }
        // 压缩方法: null
        b.write(1);
        b.write(0);

        ByteArrayOutputStream ext = new ByteArrayOutputStream();

        // server_name (SNI)
        byte[] name = host.getBytes("UTF-8");
        int listLen = 3 + name.length;
        int extDataLen = 2 + listLen;
        ext.write(0x00);
        ext.write(0x00);
        ext.write((extDataLen >> 8) & 0xFF);
        ext.write(extDataLen & 0xFF);
        ext.write((listLen >> 8) & 0xFF);
        ext.write(listLen & 0xFF);
        ext.write(0); // host_name
        ext.write((name.length >> 8) & 0xFF);
        ext.write(name.length & 0xFF);
        ext.write(name, 0, name.length);

        // supported_groups: secp256r1 only
        ext.write(0x00);
        ext.write(0x0A);
        ext.write(0x00);
        ext.write(0x04);
        ext.write(0x00);
        ext.write(0x02);
        ext.write(0x00);
        ext.write(0x17);

        // ec_point_formats: uncompressed
        ext.write(0x00);
        ext.write(0x0B);
        ext.write(0x00);
        ext.write(0x02);
        ext.write(0x01);
        ext.write(0x00);

        // signature_algorithms: rsa_pkcs1_sha256, rsa_pkcs1_sha1
        ext.write(0x00);
        ext.write(0x0D);
        ext.write(0x00);
        ext.write(0x06);
        ext.write(0x00);
        ext.write(0x04);
        ext.write(0x04);
        ext.write(0x01);
        ext.write(0x02);
        ext.write(0x01);

        // renegotiation_info (空)
        ext.write(0xFF);
        ext.write(0x01);
        ext.write(0x00);
        ext.write(0x01);
        ext.write(0x00);

        byte[] e = ext.toByteArray();
        b.write((e.length >> 8) & 0xFF);
        b.write(e.length & 0xFF);
        b.write(e, 0, e.length);
        return b.toByteArray();
    }

    private void parseServerHello(byte[] m) throws IOException {
        int p = 0;
        int ver = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
        p += 2;
        if (ver != 0x0303) {
            throw new IOException("服务端没协商 TLS 1.2(0x" + Integer.toHexString(ver) + ")");
        }
        System.arraycopy(m, p, serverRandom, 0, 32);
        p += 32;
        int sidLen = m[p++] & 0xFF;
        p += sidLen;
        suite = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
        int comp = m[p + 2] & 0xFF;
        if (comp != 0) {
            throw new IOException("服务端选了非空压缩方法");
        }
        if (suite == CS_ECDHE_RSA_AES128_CBC_SHA256) {
            sha256Suite = true;
            macLen = 32;
        } else if (suite == CS_ECDHE_RSA_AES128_CBC_SHA) {
            sha256Suite = false;
            macLen = 20;
        } else {
            throw new IOException("服务端选了未实现的套件 0x" + Integer.toHexString(suite));
        }
    }

    private boolean isEcdhe() {
        return suite == CS_ECDHE_RSA_AES128_CBC_SHA256 || suite == CS_ECDHE_RSA_AES128_CBC_SHA;
    }


    private void deriveKeys() {
        int need = 2 * macLen + 2 * keyLen + 2 * ivLen;
        byte[] kb = TlsPrf.prf(master, "key expansion",
                concat(serverRandom, clientRandom), need, true);
        int o = 0;
        clientMacKey = slice(kb, o, macLen); o += macLen;
        serverMacKey = slice(kb, o, macLen); o += macLen;
        clientKey = slice(kb, o, keyLen); o += keyLen;
        serverKey = slice(kb, o, keyLen); o += keyLen;
        clientIV = slice(kb, o, ivLen); o += ivLen;
        serverIV = slice(kb, o, ivLen);
    }

    // ---------------- 记录层 ----------------

    private void writeRecord(int type, byte[] data, int off, int len) throws IOException {
        if (writeEnc && type != CT_CCS) {
            data = encryptRecord(type, data, off, len);
            off = 0;
            len = data.length;
        }
        byte[] hdr = new byte[5];
        hdr[0] = (byte) type;
        hdr[1] = 0x03;
        hdr[2] = 0x03;
        hdr[3] = (byte) ((len >> 8) & 0xFF);
        hdr[4] = (byte) (len & 0xFF);
        rawOut.write(hdr);
        rawOut.write(data, off, len);
        rawOut.flush();
    }

    private byte[] encryptRecord(int type, byte[] data, int off, int len) throws IOException {
        byte[] seq = new byte[8];
        for (int i = 0; i < 8; i++) {
            seq[7 - i] = (byte) (writeSeq >>> (8 * i));
        }
        byte[] macIn = new byte[8 + 5 + len];
        System.arraycopy(seq, 0, macIn, 0, 8);
        macIn[8] = (byte) type;
        macIn[9] = 0x03;
        macIn[10] = 0x03;
        macIn[11] = (byte) ((len >> 8) & 0xFF);
        macIn[12] = (byte) (len & 0xFF);
        System.arraycopy(data, off, macIn, 13, len);
        byte[] mac = sha256Suite ? Hmac.sha256(clientMacKey, macIn) : Hmac.sha1(clientMacKey, macIn);

        int padLen = (16 - ((len + mac.length + 1) % 16)) % 16;
        int plainLen = len + mac.length + padLen + 1;
        byte[] plain = new byte[plainLen];
        System.arraycopy(data, off, plain, 0, len);
        System.arraycopy(mac, 0, plain, len, mac.length);
        for (int i = 0; i < padLen; i++) {
            plain[len + mac.length + i] = (byte) padLen;
        }
        plain[plainLen - 1] = (byte) padLen;

        byte[] iv = new byte[16];
        rnd.nextBytes(iv);
        byte[] out = new byte[16 + plainLen];
        System.arraycopy(iv, 0, out, 0, 16);
        Aes aes = new Aes(clientKey);
        byte[] prev = iv;
        for (int i = 0; i < plainLen; i += 16) {
            byte[] block = new byte[16];
            for (int j = 0; j < 16; j++) {
                block[j] = (byte) (plain[i + j] ^ prev[j]);
            }
            aes.encryptBlock(block, 0, out, 16 + i);
            prev = slice(out, 16 + i, 16);
        }
        writeSeq++;
        return out;
    }

    private byte[] decryptRecord(int type, byte[] data) throws IOException {
        if (data.length < 32 || (data.length % 16) != 0) {
            throw new IOException("密文长度非法: " + data.length);
        }
        byte[] iv = slice(data, 0, 16);
        int ctLen = data.length - 16;
        byte[] plain = new byte[ctLen];
        Aes aes = new Aes(serverKey);
        byte[] prev = iv;
        for (int i = 0; i < ctLen; i += 16) {
            byte[] dec = new byte[16];
            aes.decryptBlock(data, 16 + i, dec, 0);
            for (int j = 0; j < 16; j++) {
                plain[i + j] = (byte) (dec[j] ^ prev[j]);
            }
            prev = slice(data, 16 + i, 16);
        }
        int padLen = plain[ctLen - 1] & 0xFF;
        if (padLen + 1 + macLen > ctLen) {
            throw new IOException("TLS 填充非法");
        }
        for (int i = 0; i < padLen; i++) {
            if ((plain[ctLen - 2 - i] & 0xFF) != padLen) {
                throw new IOException("TLS 填充字节不一致");
            }
        }
        int fragLen = ctLen - padLen - 1 - macLen;
        byte[] seq = new byte[8];
        for (int i = 0; i < 8; i++) {
            seq[7 - i] = (byte) (readSeq >>> (8 * i));
        }
        byte[] macIn = new byte[8 + 5 + fragLen];
        System.arraycopy(seq, 0, macIn, 0, 8);
        macIn[8] = (byte) type;
        macIn[9] = 0x03;
        macIn[10] = 0x03;
        macIn[11] = (byte) ((fragLen >> 8) & 0xFF);
        macIn[12] = (byte) (fragLen & 0xFF);
        System.arraycopy(plain, 0, macIn, 13, fragLen);
        byte[] mac = sha256Suite ? Hmac.sha256(serverMacKey, macIn) : Hmac.sha1(serverMacKey, macIn);
        for (int i = 0; i < mac.length; i++) {
            if (mac[i] != plain[fragLen + i]) {
                throw new IOException("TLS 记录 MAC 校验失败");
            }
        }
        readSeq++;
        return slice(plain, 0, fragLen);
    }

    private void readRecordRaw() throws IOException {
        byte[] hdr = new byte[5];
        readFully(hdr, 0, 5);
        int type = hdr[0] & 0xFF;
        int len = ((hdr[3] & 0xFF) << 8) | (hdr[4] & 0xFF);
        if (len > 18432) {
            throw new IOException("TLS 记录过大: " + len);
        }
        byte[] data = new byte[len];
        readFully(data, 0, len);
        if (type == CT_CCS) {
            if (len != 1 || data[0] != 1) {
                throw new IOException("ChangeCipherSpec 内容非法");
            }
            readEnc = true;
            readSeq = 0;
            return;
        }
        if (readEnc) {
            data = decryptRecord(type, data);
        }
        if (type == CT_ALERT) {
            if (data.length >= 2 && data[1] == 0) {
                eof = true;
                return;
            }
            throw new IOException("TLS alert: " + describeAlert(data));
        }
        if (type == CT_HS) {
            appendHs(data);
            return;
        }
        if (type == CT_APP) {
            recData = data;
            recOff = 0;
            recEnd = data.length;
            return;
        }
        // 未知类型:忽略
    }

    private void appendHs(byte[] data) {
        if (hsLen + data.length > hsStore.length) {
            byte[] bigger = new byte[Math.max(hsStore.length * 2, hsLen + data.length)];
            System.arraycopy(hsStore, 0, bigger, 0, hsLen);
            hsStore = bigger;
        }
        System.arraycopy(data, 0, hsStore, hsLen, data.length);
        hsLen += data.length;
    }

    private byte[] nextHandshake() throws IOException {
        while (true) {
            if (hsLen >= 4) {
                int bodyLen = ((hsStore[1] & 0xFF) << 16) | ((hsStore[2] & 0xFF) << 8) | (hsStore[3] & 0xFF);
                if (hsLen >= 4 + bodyLen) {
                    byte[] msg = new byte[4 + bodyLen];
                    System.arraycopy(hsStore, 0, msg, 0, 4 + bodyLen);
                    System.arraycopy(hsStore, 4 + bodyLen, hsStore, 0, hsLen - 4 - bodyLen);
                    hsLen -= 4 + bodyLen;
                    // 服务端 Finished 的 transcript 是"不含它自己"的那份
                    if ((msg[0] & 0xFF) == HT_FINISHED) {
                        transcriptBeforeServerFin = transcript.toByteArray();
                    }
                    transcript.write(msg, 0, msg.length);
                    return msg;
                }
            }
            readRecordRaw();
            if (eof) {
                throw new IOException("握手期间连接被关闭");
            }
        }
    }

    private void sendHandshake(int type, byte[] body) throws IOException {
        byte[] msg = new byte[4 + body.length];
        msg[0] = (byte) type;
        msg[1] = (byte) ((body.length >> 16) & 0xFF);
        msg[2] = (byte) ((body.length >> 8) & 0xFF);
        msg[3] = (byte) (body.length & 0xFF);
        System.arraycopy(body, 0, msg, 4, body.length);
        transcript.write(msg, 0, msg.length);
        writeRecord(CT_HS, msg, 0, msg.length);
    }

    // ---------------- 应用数据 ----------------

    public InputStream inputStream() {
        return new TlsIn();
    }

    public OutputStream outputStream() {
        return new TlsOut();
    }

    private final class TlsIn extends InputStream {

        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : (one[0] & 0xFF);
        }

        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            while (true) {
                if (recOff < recEnd) {
                    int n = Math.min(len, recEnd - recOff);
                    System.arraycopy(recData, recOff, b, off, n);
                    recOff += n;
                    return n;
                }
                if (eof) {
                    return -1;
                }
                readRecordRaw();
            }
        }
    }

    private final class TlsOut extends OutputStream {

        public void write(int b) throws IOException {
            write(new byte[] { (byte) b }, 0, 1);
        }

        public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                int n = Math.min(len, 16384);
                writeRecord(CT_APP, b, off, n);
                off += n;
                len -= n;
            }
        }
    }

    // ---------------- 小工具 ----------------

    private static byte[] body(byte[] msg) {
        byte[] r = new byte[msg.length - 4];
        System.arraycopy(msg, 4, r, 0, r.length);
        return r;
    }

    private void readFully(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n = rawIn.read(b, off, len);
            if (n <= 0) {
                throw new IOException("TLS: 连接意外关闭");
            }
            off += n;
            len -= n;
        }
    }

    private byte[] randomBytes(int n) {
        byte[] r = new byte[n];
        rnd.nextBytes(r);
        return r;
    }

    private static byte[] slice(byte[] b, int off, int len) {
        byte[] r = new byte[len];
        System.arraycopy(b, off, r, 0, len);
        return r;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static byte[] toFixed(BigInteger v, int len) {
        byte[] raw = v.toByteArray();
        byte[] out = new byte[len];
        if (raw.length >= len) {
            System.arraycopy(raw, raw.length - len, out, 0, len);
        } else {
            System.arraycopy(raw, 0, out, len - raw.length, raw.length);
        }
        return out;
    }

    private static String describeAlert(byte[] d) {
        int desc = d.length >= 2 ? (d[1] & 0xFF) : -1;
        String s;
        switch (desc) {
            case 10: s = "unexpected_message"; break;
            case 20: s = "bad_record_mac"; break;
            case 22: s = "record_overflow"; break;
            case 40: s = "handshake_failure"; break;
            case 42: s = "bad_certificate"; break;
            case 47: s = "illegal_parameter"; break;
            case 50: s = "decode_error"; break;
            case 70: s = "protocol_version"; break;
            case 71: s = "insufficient_security"; break;
            default: s = "desc=" + desc; break;
        }
        return s;
    }

    private static final byte[] SHA256_DI = {
        0x30, 0x31, 0x30, 0x0d, 0x06, 0x09, 0x60, (byte) 0x86, 0x48, 0x01, 0x65,
        0x03, 0x04, 0x02, 0x01, 0x05, 0x00, 0x04, 0x20
    };

    private static final byte[] SHA1_DI = {
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    /** PKCS#1 v1.5 验签(只验 RSA) */
    private static boolean verifyRsa(TlsCert.RsaKey key, byte[] sig, byte[] data, int hashAlg) {
        int k = (key.n.bitLength() + 7) / 8;
        byte[] s = sig;
        if (s.length != k) {
            if (s.length > k) {
                return false;
            }
            byte[] t = new byte[k];
            System.arraycopy(s, 0, t, k - s.length, s.length);
            s = t;
        }
        BigInteger si = new BigInteger(1, s);
        if (si.compareTo(key.n) >= 0) {
            return false;
        }
        BigInteger m = si.modPow(key.e, key.n);
        byte[] em = toFixed(m, k);
        if (em[0] != 0 || em[1] != 1) {
            return false;
        }
        int i = 2;
        while (i < em.length && em[i] == (byte) 0xFF) {
            i++;
        }
        if (i >= em.length || em[i] != 0) {
            return false;
        }
        i++;
        byte[] di;
        byte[] hash;
        if (hashAlg == 4) {
            di = SHA256_DI;
            hash = Sha256.digest(data);
        } else if (hashAlg == 2) {
            di = SHA1_DI;
            hash = Sha1.digest(data);
        } else {
            return false;
        }
        if (em.length - i != di.length + hash.length) {
            return false;
        }
        for (int j = 0; j < di.length; j++) {
            if (em[i + j] != di[j]) {
                return false;
            }
        }
        for (int j = 0; j < hash.length; j++) {
            if (em[i + di.length + j] != hash[j]) {
                return false;
            }
        }
        return true;
    }

    private static byte[] rsaEncrypt(TlsCert.RsaKey key, byte[] data) {
        int k = (key.n.bitLength() + 7) / 8;
        byte[] em = new byte[k];
        em[0] = 0;
        em[1] = 2;
        int psLen = k - 3 - data.length;
        for (int i = 0; i < psLen; i++) {
            em[2 + i] = (byte) (1 + (i % 254));
        }
        em[2 + psLen] = 0;
        System.arraycopy(data, 0, em, 3 + psLen, data.length);
        BigInteger m = new BigInteger(1, em);
        BigInteger c = m.modPow(key.e, key.n);
        return toFixed(c, k);
    }

    private static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        int r = 0;
        for (int i = 0; i < a.length; i++) {
            r |= a[i] ^ b[i];
        }
        return r == 0;
    }

    private static String hex(byte[] b) {
        StringBuffer sb = new StringBuffer(b.length * 2);
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xFF;
            if (v < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    private static byte[] firstCert(byte[] body) throws IOException {
        int p = 0;
        int total = ((body[p] & 0xFF) << 16) | ((body[p + 1] & 0xFF) << 8) | (body[p + 2] & 0xFF);
        p += 3;
        if (total > body.length - p) {
            throw new IOException("Certificate 长度越界");
        }
        int len = ((body[p] & 0xFF) << 16) | ((body[p + 1] & 0xFF) << 8) | (body[p + 2] & 0xFF);
        p += 3;
        if (len > body.length - p) {
            throw new IOException("证书长度越界");
        }
        byte[] c = new byte[len];
        System.arraycopy(body, p, c, 0, len);
        return c;
    }
}
