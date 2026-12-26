package com.qq.client.tls;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Random;

import com.qq.client.util.RandomBytes;

/**
 * 自带的 TLS 1.2 客户端。
 *
 * 为什么必须自己写:J2ME 没有可用的系统 TLS(MIDP 的 HttpsConnection 只有请求/响应语义,
 * 撑不起 WebSocket 的全双工;SecureConnection 是可选包,KEmulator 也没实现),
 * 而 Cloudflare 这类现代边缘只接 ECDHE 套件。
 *
 * 支持:
 *   TLS 1.0 / 1.1 / 1.2 / 1.3(同一个 ClientHello 同时给出,由服务端选),SNI
 *   1.2/1.1/1.0 套件: ECDHE_{RSA,ECDSA}_AES128_{CBC_SHA256,CBC_SHA,GCM_SHA256}
 *     (0xC027/0xC013/0xC02F,0xC023/0xC009/0xC02B),签名 PKCS#1 v1.5 / PSS / ECDSA
 *   1.3 套件: TLS_AES_128_GCM_SHA256(0x1301),P-256 ECDHE + HKDF + AEAD
 *   记录层: AES-128-CBC+HMAC(显式/隐式 IV)、AES-128-GCM(AEAD)
 *   会话恢复: TLS 1.3 PSK ticket(含 0-RTT early data)、TLS 1.2 session id / ticket
 *
 * 不做: 证书链校验、客户端证书。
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
    private static final int CS_ECDHE_RSA_AES128_GCM_SHA256 = 0xC02F;
    private static final int CS_ECDHE_ECDSA_AES128_CBC_SHA256 = 0xC023;
    private static final int CS_ECDHE_ECDSA_AES128_CBC_SHA = 0xC009;
    private static final int CS_ECDHE_ECDSA_AES128_GCM_SHA256 = 0xC02B;
    private static final int CS_DHE_RSA_AES128_CBC_SHA256 = 0x0067;
    private static final int CS_RSA_AES128_CBC_SHA256 = 0x003C;

    private static final int HT_NEW_SESSION_TICKET = 4;
    private static final int HT_END_OF_EARLY_DATA = 5;
    private static final int HT_KEY_UPDATE = 24;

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
    /** TLS 1.2 的 AEAD(0xC02F/0xC02B)与 ECDSA 套件标记 */
    private boolean aeadSuite;
    private boolean ecdsaSuite;
    private byte[] clientGcmKey, serverGcmKey, clientGcmSalt, serverGcmSalt;
    private AesGcm readGcm12, writeGcm12;
    private byte[] serverSessionId;
    /** 服务端同意用 Extended Master Secret(RFC 7627) */
    private boolean extendedMaster;
    private boolean readEnc, writeEnc;
    private long readSeq, writeSeq;
    /** 协商出的记录层版本(0x0301/0x0302/0x0303) */
    private int recordVersion = 0x0303;

    // ---- TLS 1.3 ----
    private boolean tls13;
    private BigInteger keySharePriv;
    private byte[] serverKeyShare;
    private byte[] hsSecret, clientHsSecret, serverHsSecret;
    private byte[] clientAppSecret, serverAppSecret;
    private byte[] readIv13, writeIv13;
    private AesGcm readGcm, writeGcm;
    /** TLS 1.0 的隐式 IV(链式,不是每记录随机) */
    private byte[] writeIv10, readIv10;
    private boolean eof;

    // ---- 会话恢复 / 0-RTT ----
    private TlsSession resume;
    private byte[] offeredPsk;
    private boolean pskAccepted;
    private boolean earlyDataOffered;
    private boolean earlyDataSent;
    private boolean earlyDataAccepted;
    private byte[] earlyData;
    /** 0-RTT 写密钥与最后序号:EndOfEarlyData 仍用 0-RTT 密钥加密 */
    private AesGcm earlyWriteGcm;
    private byte[] earlyWriteIv;
    private long earlyWriteSeq;
    private byte[] resumptionMaster;
    private int pskBindersOffset = -1;
    private boolean resumed;
    private boolean hsDone13;
    private byte[] ticket12;
    private long ticket12Lifetime;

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

    /** 0-RTT:下次握手时在 ClientHello 之后立即发送这段数据(仅 TLS 1.3 且票据允许) */
    public void setEarlyData(byte[] data) {
        this.earlyData = data;
    }

    /** 本次连接是否通过恢复握手完成(TLS 1.3 PSK 或 TLS 1.2 缩写握手) */
    public boolean isResumed() {
        return resumed;
    }

    /** 0-RTT 数据是否被服务端接受;没被接受时调用方要在握手完成后重发 */
    public boolean isEarlyDataAccepted() {
        return earlyDataAccepted;
    }

    // ---------------- 入口 ----------------

    public void handshake() throws IOException {
        RandomBytes.fill(rnd, clientRandom);
        TlsSession cand = TlsSessionCache.get(host);
        if (cand != null && isUsable(cand)) {
            resume = cand;
            if (cand.version == 0x0304) {
                offeredPsk = cand.psk;
            }
        }
        pskBindersOffset = -1;
        earlyDataOffered = false;
        byte[] ch = buildClientHello();
        if (resume != null && resume.version == 0x0304) {
            fillPskBinder(ch);
        }
        sendHandshake(HT_CLIENT_HELLO, ch);
        if (earlyDataOffered) {
            writeEarlyData();
        }

        byte[] msg = nextHandshake();
        if ((msg[0] & 0xFF) != HT_SERVER_HELLO) {
            throw new IOException("期望 ServerHello,收到类型 " + (msg[0] & 0xFF));
        }
        parseServerHello(body(msg));
        if (tls13) {
            handshake13();
            return;
        }

        // TLS 1.2/1.1/1.0:缓存里有同版本同套件的会话就先试探恢复
        byte[] pending = null;
        boolean tried12 = resume != null && resume.version <= 0x0303
                && recordVersion == resume.version && suite == resume.suite
                && resume.master != null;
        if (tried12) {
            master = resume.master;
            boolean sawCcs = false;
            while (true) {
                while (hsLen == 0 && !readEnc) {
                    readRecordRaw();
                    if (eof) {
                        throw new IOException("握手期间连接被关闭");
                    }
                }
                if (hsLen > 0) {
                    byte[] mm = takeBuffered();
                    if ((mm[0] & 0xFF) == HT_NEW_SESSION_TICKET) {
                        // 恢复时服务端可能先续一张 ticket
                        parse12Ticket(body(mm));
                        continue;
                    }
                    pending = mm;
                    break;
                }
                sawCcs = readEnc;
                break;
            }
            if (pending == null && sawCcs) {
                // 缩写握手:新随机数 + 旧主密钥重新导出密钥;服务端先 Finished,
                // 客户端后 Finished(与完整握手的顺序相反)
                deriveKeys();
                finishServerFinished();
                writeRecord(CT_CCS, new byte[] { 0x01 }, 0, 1);
                writeEnc = true;
                writeSeq = 0;
                byte[] cv = prf(master, "client finished",
                        transcriptHash(transcript.toByteArray()), 12);
                sendHandshake(HT_FINISHED, cv);
                remember12();
                resumed = true;
                return;
            }
        }

        byte[] cert = null;
        byte[] ske = null;
        while (true) {
            byte[] m2;
            if (pending != null) {
                m2 = pending;
                pending = null;
            } else {
                m2 = nextHandshake();
            }
            int type = m2[0] & 0xFF;
            if (type == HT_CERTIFICATE) {
                cert = body(m2);
            } else if (type == HT_SERVER_KEY_EXCHANGE) {
                ske = body(m2);
            } else if (type == HT_SERVER_HELLO_DONE) {
                break;
            } else if (type == 0) {
                // HelloRequest,忽略
            } else if (type == 13) {
                throw new IOException("服务端要求客户端证书,不支持");
            }
        }
        if (cert == null) {
            throw new IOException("握手缺少 Certificate");
        }
        byte[] leaf = firstCert(cert);
        checkValidity(leaf);
        if (pinSha256 != null && pinSha256.length() > 0) {
            String got = hex(Sha256.digest(leaf));
            if (!got.equalsIgnoreCase(pinSha256)) {
                throw new IOException("证书指纹不匹配: 期望 " + pinSha256 + " 实际 " + got);
            }
        }

        TlsCert.RsaKey rsa = ecdsaSuite ? null : TlsCert.rsaPublicKey(leaf);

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
            int hashAlg;
            int sigAlg;
            int sigLen;
            if (recordVersion >= 0x0303) {
                hashAlg = ske[p] & 0xFF;
                sigAlg = ske[p + 1] & 0xFF;
                p += 2;
                sigLen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
                p += 2;
            } else {
                // TLS 1.0/1.1 的 ServerKeyExchange 没有 SignatureAndHashAlgorithm
                hashAlg = 2;
                sigAlg = ecdsaSuite ? 3 : 1;
                sigLen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
                p += 2;
            }
            byte[] sig = new byte[sigLen];
            System.arraycopy(ske, p, sig, 0, sigLen);

            byte[] signed = new byte[32 + 32 + (sigOff)];
            System.arraycopy(clientRandom, 0, signed, 0, 32);
            System.arraycopy(serverRandom, 0, signed, 32, 32);
            System.arraycopy(ske, 0, signed, 64, sigOff);
            if (!verifySkeSig(signed, sig, hashAlg, sigAlg, leaf, rsa)) {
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
            int hashAlg;
            int sigAlg;
            int sigLen;
            if (recordVersion >= 0x0303) {
                hashAlg = ske[p] & 0xFF;
                sigAlg = ske[p + 1] & 0xFF;
                p += 2;
                sigLen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
                p += 2;
            } else {
                // TLS 1.0/1.1 的 ServerKeyExchange 没有 SignatureAndHashAlgorithm,
                // 固定用 SHA1 + RSA PKCS#1 v1.5
                hashAlg = 2;
                sigAlg = ecdsaSuite ? 3 : 1;
                sigLen = ((ske[p] & 0xFF) << 8) | (ske[p + 1] & 0xFF);
                p += 2;
            }
            byte[] sig = slice(ske, p, sigLen);

            byte[] signed = new byte[32 + 32 + sigOff];
            System.arraycopy(clientRandom, 0, signed, 0, 32);
            System.arraycopy(serverRandom, 0, signed, 32, 32);
            System.arraycopy(ske, 0, signed, 64, sigOff);
            if (!verifySkeSig(signed, sig, hashAlg, sigAlg, leaf, rsa)) {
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

        // ClientKeyExchange 先进 transcript:EMS 的 session_hash 要覆盖到 CKE 为止
        sendHandshake(HT_CLIENT_KEY_EXCHANGE, clientPublicMsg);

        // TLS 1.2 的 PRF 对所有套件都是 P_SHA256;sha256Suite 只影响记录层 MAC
        if (extendedMaster) {
            master = prf(premaster, "extended master secret",
                    transcriptHash(transcript.toByteArray()), 48);
        } else {
            master = prf(premaster, "master secret",
                    concat(clientRandom, serverRandom), 48);
        }
        deriveKeys();

        // ChangeCipherSpec
        writeRecord(CT_CCS, new byte[] { 0x01 }, 0, 1);
        writeEnc = true;
        writeSeq = 0;

        // Finished
        byte[] clientVerify = prf(master, "client finished",
                transcriptHash(transcript.toByteArray()), 12);
        byte[] fin = new byte[12];
        System.arraycopy(clientVerify, 0, fin, 0, 12);
        sendHandshake(HT_FINISHED, fin);

        finishServerFinished();
        remember12();
    }

    /** 读完服务端 CCS 后的握手消息:可能夹一张 NewSessionTicket,最后是 Finished */
    private void finishServerFinished() throws IOException {
        while (true) {
            byte[] serverFin = nextHandshake();
            int type = serverFin[0] & 0xFF;
            if (type == HT_NEW_SESSION_TICKET) {
                parse12Ticket(body(serverFin));
                continue;
            }
            if (type != HT_FINISHED) {
                throw new IOException("期望服务端 Finished,收到类型 " + type);
            }
            byte[] expect = prf(master, "server finished",
                    transcriptHash(transcriptBeforeServerFin), 12);
            if (!constantTimeEquals(expect, body(serverFin))) {
                throw new IOException("服务端 Finished 校验失败");
            }
            return;
        }
    }

    private void parse12Ticket(byte[] body) throws IOException {
        if (body.length < 6) {
            throw new IOException("NewSessionTicket 过短");
        }
        long lifetime = readU32(body, 0);
        int len = ((body[4] & 0xFF) << 8) | (body[5] & 0xFF);
        if (6 + len > body.length) {
            throw new IOException("NewSessionTicket 长度越界");
        }
        ticket12 = slice(body, 6, len);
        ticket12Lifetime = lifetime;
    }

    private void remember12() {
        TlsSession s = new TlsSession();
        s.host = host;
        s.version = recordVersion;
        s.suite = suite;
        s.master = master;
        s.sessionId = serverSessionId;
        s.ticket = ticket12 != null ? ticket12
                : (resume != null && resume.version <= 0x0303 ? resume.ticket : null);
        s.lifetime = ticket12 != null ? ticket12Lifetime
                : (resume != null && resume.version <= 0x0303 ? resume.lifetime : 0);
        s.receivedAt = System.currentTimeMillis();
        TlsSessionCache.put(host, s);
    }

    private static boolean isUsable(TlsSession s) {
        if (s.version == 0x0304) {
            if (s.ticket == null || s.psk == null || s.lifetime <= 0) {
                return false;
            }
            long age = (System.currentTimeMillis() - s.receivedAt) / 1000L;
            return age >= 0 && age < s.lifetime;
        }
        if (s.master == null) {
            return false;
        }
        return (s.ticket != null && s.ticket.length > 0)
                || (s.sessionId != null && s.sessionId.length > 0);
    }

    private static long readU32(byte[] b, int off) {
        return ((long) (b[off] & 0xFF) << 24)
                | ((long) (b[off + 1] & 0xFF) << 16)
                | ((long) (b[off + 2] & 0xFF) << 8)
                | (long) (b[off + 3] & 0xFF);
    }

    /** nextHandshake 已经把服务端 Finished 写进 transcript,校验要用之前的那份 */
    private byte[] transcriptBeforeServerFin;

    // ---------------- ClientHello ----------------

    private byte[] buildClientHello() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(0x03);
        b.write(0x03);
        b.write(clientRandom, 0, 32);
        byte[] sid = (resume != null && resume.version <= 0x0303) ? resume.sessionId : null;
        if (sid != null && sid.length > 0) {
            b.write(sid.length);
            b.write(sid, 0, sid.length);
        } else {
            b.write(0);
        }

        int[] suites = {
            0x1301,                         // TLS_AES_128_GCM_SHA256
            CS_ECDHE_RSA_AES128_GCM_SHA256,
            CS_ECDHE_ECDSA_AES128_GCM_SHA256,
            CS_ECDHE_RSA_AES128_CBC_SHA256,
            CS_ECDHE_ECDSA_AES128_CBC_SHA256,
            CS_ECDHE_RSA_AES128_CBC_SHA,
            CS_ECDHE_ECDSA_AES128_CBC_SHA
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

        // signature_algorithms: pss_rsae_sha256, ecdsa_secp256r1_sha256,
        //                       rsa_pkcs1_sha256, rsa_pkcs1_sha1, ecdsa_sha1
        ext.write(0x00);
        ext.write(0x0D);
        ext.write(0x00);
        ext.write(0x0C);
        ext.write(0x00);
        ext.write(0x0A);
        ext.write(0x08); ext.write(0x04);
        ext.write(0x04); ext.write(0x03);
        ext.write(0x04); ext.write(0x01);
        ext.write(0x02); ext.write(0x01);
        ext.write(0x02); ext.write(0x03);

        // supported_versions: TLS 1.3, 1.2, 1.1, 1.0
        ext.write(0x00); ext.write(0x2B);
        ext.write(0x00); ext.write(0x09);
        ext.write(0x08);
        ext.write(0x03); ext.write(0x04);
        ext.write(0x03); ext.write(0x03);
        ext.write(0x03); ext.write(0x02);
        ext.write(0x03); ext.write(0x01);

        // key_share: secp256r1
        if (keySharePriv == null) {
            keySharePriv = new BigInteger(1, randomBytes(32)).mod(P256.order());
            if (keySharePriv.signum() == 0) {
                keySharePriv = BigInteger.ONE;
            }
        }
        BigInteger[] kp = P256.generatePublic(keySharePriv);
        byte[] point = new byte[65];
        point[0] = 0x04;
        System.arraycopy(P256.toBytes(kp[0], 32), 0, point, 1, 32);
        System.arraycopy(P256.toBytes(kp[1], 32), 0, point, 33, 32);
        ext.write(0x00); ext.write(0x33);
        ext.write(0x00); ext.write(0x47);
        ext.write(0x00); ext.write(0x45);
        ext.write(0x00); ext.write(0x17);
        ext.write(0x00); ext.write(0x41);
        ext.write(point, 0, 65);

        // psk_key_exchange_modes: psk_dhe_ke
        ext.write(0x00); ext.write(0x2D);
        ext.write(0x00); ext.write(0x02);
        ext.write(0x01); ext.write(0x01);

        // extended_master_secret (RFC 7627):空扩展,服务端回显才生效
        ext.write(0x00);
        ext.write(0x17);
        ext.write(0x00);
        ext.write(0x00);

        // renegotiation_info (空)
        ext.write(0xFF);
        ext.write(0x01);
        ext.write(0x00);
        ext.write(0x01);
        ext.write(0x00);

        // session_ticket (RFC 5077):扩展体就是票据原文;没有票据时发空扩展表示支持
        byte[] t12 = (resume != null && resume.version <= 0x0303) ? resume.ticket : null;
        int t12len = (t12 == null) ? 0 : t12.length;
        ext.write(0x00);
        ext.write(0x23);
        ext.write((t12len >> 8) & 0xFF);
        ext.write(t12len & 0xFF);
        if (t12len > 0) {
            ext.write(t12, 0, t12len);
        }

        // early_data(仅 TLS 1.3 恢复且票据允许时)
        if (resume != null && resume.version == 0x0304 && earlyData != null
                && earlyData.length > 0 && resume.maxEarlyData >= earlyData.length) {
            ext.write(0x00);
            ext.write(0x2A);
            ext.write(0x00);
            ext.write(0x00);
            earlyDataOffered = true;
        }

        // pre_shared_key 必须是 ClientHello 的最后一个扩展
        boolean withPsk = resume != null && resume.version == 0x0304
                && resume.ticket != null && resume.ticket.length > 0;
        if (withPsk) {
            appendPskExtension(ext);
        }

        int beforeExt = b.size();
        byte[] e = ext.toByteArray();
        b.write((e.length >> 8) & 0xFF);
        b.write(e.length & 0xFF);
        b.write(e, 0, e.length);
        if (withPsk) {
            // 绑定器列表(2 字节向量长度 + 1 字节条目长度 + 32 字节 binder)在扩展末尾
            pskBindersOffset = beforeExt + 2 + e.length - 35;
        }
        return b.toByteArray();
    }

    private void appendPskExtension(ByteArrayOutputStream ext) throws IOException {
        int tlen = resume.ticket.length;
        int idLen = 2 + tlen + 4;
        int extLen = 2 + idLen + 2 + 1 + 32;
        ext.write(0x00);
        ext.write(0x29);
        ext.write((extLen >> 8) & 0xFF);
        ext.write(extLen & 0xFF);
        ext.write((idLen >> 8) & 0xFF);
        ext.write(idLen & 0xFF);
        ext.write((tlen >> 8) & 0xFF);
        ext.write(tlen & 0xFF);
        ext.write(resume.ticket, 0, tlen);
        long age = (System.currentTimeMillis() - resume.receivedAt) + resume.ageAdd;
        int obf = (int) (age & 0xFFFFFFFFL);
        ext.write((obf >>> 24) & 0xFF);
        ext.write((obf >>> 16) & 0xFF);
        ext.write((obf >>> 8) & 0xFF);
        ext.write(obf & 0xFF);
        ext.write(0x00);
        ext.write(33);
        ext.write(32);
        for (int i = 0; i < 32; i++) {
            ext.write(0);
        }
    }

    /** 填 binder:对截断到 identities 结尾的 ClientHello(仍是完整握手消息)做 HMAC */
    private void fillPskBinder(byte[] ch) {
        if (pskBindersOffset < 0 || offeredPsk == null) {
            return;
        }
        byte[] prefix = new byte[4 + pskBindersOffset];
        prefix[0] = (byte) HT_CLIENT_HELLO;
        prefix[1] = (byte) ((ch.length >> 16) & 0xFF);
        prefix[2] = (byte) ((ch.length >> 8) & 0xFF);
        prefix[3] = (byte) (ch.length & 0xFF);
        System.arraycopy(ch, 0, prefix, 4, pskBindersOffset);
        byte[] zeros = new byte[32];
        byte[] earlySecret = Hkdf.extract(zeros, offeredPsk);
        byte[] binderKey = Hkdf.expandLabel(earlySecret, "res binder",
                Sha256.digest(new byte[0]), 32);
        byte[] finishedKey = Hkdf.expandLabel(binderKey, "finished", new byte[0], 32);
        byte[] binder = Hmac.sha256(finishedKey, Sha256.digest(prefix));
        System.arraycopy(binder, 0, ch, pskBindersOffset + 3, 32);
    }

    private void writeEarlyData() throws IOException {
        byte[] zeros = new byte[32];
        byte[] earlySecret = Hkdf.extract(zeros, offeredPsk);
        byte[] th = Sha256.digest(transcript.toByteArray());
        byte[] secret = Hkdf.expandLabel(earlySecret, "c e traffic", th, 32);
        writeGcm = new AesGcm(Hkdf.expandLabel(secret, "key", new byte[0], 16));
        writeIv13 = Hkdf.expandLabel(secret, "iv", new byte[0], 12);
        writeSeq = 0;
        int off = 0;
        while (off < earlyData.length) {
            int n = Math.min(16384, earlyData.length - off);
            writeRecord13(CT_APP, earlyData, off, n);
            off += n;
        }
        earlyWriteGcm = writeGcm;
        earlyWriteIv = writeIv13;
        earlyWriteSeq = writeSeq;
        earlyDataSent = true;
    }

    private void parseServerHello(byte[] m) throws IOException {
        int p = 0;
        int ver = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
        p += 2;
        if (ver != 0x0301 && ver != 0x0302 && ver != 0x0303) {
            throw new IOException("不支持的服务器版本 0x" + Integer.toHexString(ver));
        }
        recordVersion = ver;
        System.arraycopy(m, p, serverRandom, 0, 32);
        p += 32;
        int sidLen = m[p++] & 0xFF;
        serverSessionId = slice(m, p, sidLen);
        p += sidLen;
        suite = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
        int comp = m[p + 2] & 0xFF;
        p += 3;
        if (comp != 0) {
            throw new IOException("服务端选了非空压缩方法");
        }
        tls13 = false;
        serverKeyShare = null;
        extendedMaster = false;
        boolean pskSelected = false;
        if (p + 2 <= m.length) {
            int extLen = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
            p += 2;
            int end = Math.min(m.length, p + extLen);
            while (p + 4 <= end) {
                int type = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
                int len = ((m[p + 2] & 0xFF) << 8) | (m[p + 3] & 0xFF);
                p += 4;
                if (type == 0x002B && len >= 2) {
                    int v = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
                    if (v == 0x0304) {
                        tls13 = true;
                    }
                } else if (type == 0x0033 && len >= 4) {
                    int group = ((m[p] & 0xFF) << 8) | (m[p + 1] & 0xFF);
                    int kl = ((m[p + 2] & 0xFF) << 8) | (m[p + 3] & 0xFF);
                    if (group == 0x0017 && kl > 0 && p + 4 + kl <= end) {
                        serverKeyShare = new byte[kl];
                        System.arraycopy(m, p + 4, serverKeyShare, 0, kl);
                    }
                } else if (type == 0x0029 && len >= 2) {
                    // pre_shared_key: selected_identity(2)
                    pskSelected = true;
                } else if (type == 0x0017) {
                    // extended_master_secret
                    extendedMaster = true;
                }
                p += len;
            }
        }
        if (tls13) {
            if (suite != 0x1301) {
                throw new IOException("TLS 1.3 只支持 TLS_AES_128_GCM_SHA256,服务端选了 0x"
                        + Integer.toHexString(suite));
            }
            pskAccepted = pskSelected;
            return;
        }
        aeadSuite = false;
        ecdsaSuite = false;
        if (suite == CS_ECDHE_RSA_AES128_CBC_SHA256) {
            sha256Suite = true;
            macLen = 32;
        } else if (suite == CS_ECDHE_RSA_AES128_CBC_SHA) {
            sha256Suite = false;
            macLen = 20;
        } else if (suite == CS_ECDHE_RSA_AES128_GCM_SHA256) {
            aeadSuite = true;
            sha256Suite = true;
        } else if (suite == CS_ECDHE_ECDSA_AES128_GCM_SHA256) {
            aeadSuite = true;
            ecdsaSuite = true;
            sha256Suite = true;
        } else if (suite == CS_ECDHE_ECDSA_AES128_CBC_SHA256) {
            ecdsaSuite = true;
            sha256Suite = true;
            macLen = 32;
        } else if (suite == CS_ECDHE_ECDSA_AES128_CBC_SHA) {
            ecdsaSuite = true;
            sha256Suite = false;
            macLen = 20;
        } else {
            throw new IOException("服务端选了未实现的套件 0x" + Integer.toHexString(suite));
        }
    }

    private boolean isEcdhe() {
        return suite == CS_ECDHE_RSA_AES128_CBC_SHA256
                || suite == CS_ECDHE_RSA_AES128_CBC_SHA
                || suite == CS_ECDHE_RSA_AES128_GCM_SHA256
                || suite == CS_ECDHE_ECDSA_AES128_CBC_SHA256
                || suite == CS_ECDHE_ECDSA_AES128_CBC_SHA
                || suite == CS_ECDHE_ECDSA_AES128_GCM_SHA256;
    }


    private void deriveKeys() {
        if (aeadSuite) {
            byte[] kb = prf(master, "key expansion",
                    concat(serverRandom, clientRandom), 2 * keyLen + 2 * 4);
            clientGcmKey = slice(kb, 0, 16);
            serverGcmKey = slice(kb, 16, 16);
            clientGcmSalt = slice(kb, 32, 4);
            serverGcmSalt = slice(kb, 36, 4);
            writeGcm12 = new AesGcm(clientGcmKey);
            readGcm12 = new AesGcm(serverGcmKey);
            return;
        }
        int need = 2 * macLen + 2 * keyLen + 2 * ivLen;
        byte[] kb = prf(master, "key expansion",
                concat(serverRandom, clientRandom), need);
        int o = 0;
        clientMacKey = slice(kb, o, macLen); o += macLen;
        serverMacKey = slice(kb, o, macLen); o += macLen;
        clientKey = slice(kb, o, keyLen); o += keyLen;
        serverKey = slice(kb, o, keyLen); o += keyLen;
        clientIV = slice(kb, o, ivLen); o += ivLen;
        serverIV = slice(kb, o, ivLen);
        writeIv10 = clientIV;
        readIv10 = serverIV;
    }

    private boolean legacyPrf() {
        return recordVersion < 0x0303;
    }

    private byte[] prf(byte[] secret, String label, byte[] seed, int len) {
        if (legacyPrf()) {
            return TlsPrf.prfLegacy(secret, label, seed, len);
        }
        return TlsPrf.prf(secret, label, seed, len, true);
    }

    /** TLS 1.0/1.1 的 Finished 哈希是 MD5||SHA1,TLS 1.2 是 SHA256 */
    private byte[] transcriptHash(byte[] data) {
        if (legacyPrf()) {
            byte[] md5 = Md5.digest(data);
            byte[] sha1 = Sha1.digest(data);
            byte[] r = new byte[md5.length + sha1.length];
            System.arraycopy(md5, 0, r, 0, md5.length);
            System.arraycopy(sha1, 0, r, md5.length, sha1.length);
            return r;
        }
        return Sha256.digest(data);
    }

    // ---------------- 记录层 ----------------

    private void writeRecord(int type, byte[] data, int off, int len) throws IOException {
        if (tls13) {
            writeRecord13(type, data, off, len);
            return;
        }
        if (writeEnc && type != CT_CCS) {
            data = encryptRecord(type, data, off, len);
            off = 0;
            len = data.length;
        }
        byte[] hdr = new byte[5];
        hdr[0] = (byte) type;
        hdr[1] = (byte) ((recordVersion >> 8) & 0xFF);
        hdr[2] = (byte) (recordVersion & 0xFF);
        hdr[3] = (byte) ((len >> 8) & 0xFF);
        hdr[4] = (byte) (len & 0xFF);
        rawOut.write(hdr);
        rawOut.write(data, off, len);
        rawOut.flush();
    }

    private byte[] encryptRecord(int type, byte[] data, int off, int len) throws IOException {
        if (aeadSuite) {
            return encryptRecordGcm(type, data, off, len);
        }
        byte[] seq = new byte[8];
        for (int i = 0; i < 8; i++) {
            seq[7 - i] = (byte) (writeSeq >>> (8 * i));
        }
        byte[] macIn = new byte[8 + 5 + len];
        System.arraycopy(seq, 0, macIn, 0, 8);
        macIn[8] = (byte) type;
        macIn[9] = (byte) ((recordVersion >> 8) & 0xFF);
        macIn[10] = (byte) (recordVersion & 0xFF);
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

        boolean implicit = recordVersion < 0x0302;
        byte[] iv;
        if (implicit) {
            iv = writeIv10;
        } else {
            iv = new byte[16];
            RandomBytes.fill(rnd, iv);
        }
        byte[] ct = new byte[plainLen];
        Aes aes = new Aes(clientKey);
        byte[] prev = iv;
        for (int i = 0; i < plainLen; i += 16) {
            byte[] block = new byte[16];
            for (int j = 0; j < 16; j++) {
                block[j] = (byte) (plain[i + j] ^ prev[j]);
            }
            aes.encryptBlock(block, 0, ct, i);
            prev = slice(ct, i, 16);
        }
        writeSeq++;
        if (implicit) {
            writeIv10 = slice(ct, ct.length - 16, 16);
            return ct;
        }
        byte[] out = new byte[16 + ct.length];
        System.arraycopy(iv, 0, out, 0, 16);
        System.arraycopy(ct, 0, out, 16, ct.length);
        return out;
    }

    private byte[] decryptRecord(int type, byte[] data) throws IOException {
        if (aeadSuite) {
            return decryptRecordGcm(type, data);
        }
        boolean implicit = recordVersion < 0x0302;
        byte[] iv;
        int ctOff;
        int ctLen;
        if (implicit) {
            if (data.length < 16 || (data.length % 16) != 0) {
                throw new IOException("密文长度非法: " + data.length);
            }
            iv = readIv10;
            ctOff = 0;
            ctLen = data.length;
        } else {
            if (data.length < 32 || (data.length % 16) != 0) {
                throw new IOException("密文长度非法: " + data.length);
            }
            iv = slice(data, 0, 16);
            ctOff = 16;
            ctLen = data.length - 16;
        }
        byte[] plain = new byte[ctLen];
        Aes aes = new Aes(serverKey);
        byte[] prev = iv;
        for (int i = 0; i < ctLen; i += 16) {
            byte[] dec = new byte[16];
            aes.decryptBlock(data, ctOff + i, dec, 0);
            for (int j = 0; j < 16; j++) {
                plain[i + j] = (byte) (dec[j] ^ prev[j]);
            }
            prev = slice(data, ctOff + i, 16);
        }
        if (implicit) {
            readIv10 = slice(data, ctLen - 16, 16);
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
        macIn[9] = (byte) ((recordVersion >> 8) & 0xFF);
        macIn[10] = (byte) (recordVersion & 0xFF);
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

    /** TLS 1.2 的 AES-GCM:explicit_nonce(8) || ciphertext || tag(16),AAD 带序列号 */
    private byte[] encryptRecordGcm(int type, byte[] data, int off, int len) {
        byte[] explicit = new byte[8];
        for (int i = 0; i < 8; i++) {
            explicit[7 - i] = (byte) (writeSeq >>> (8 * i));
        }
        byte[] nonce = new byte[12];
        System.arraycopy(clientGcmSalt, 0, nonce, 0, 4);
        System.arraycopy(explicit, 0, nonce, 4, 8);
        byte[] aad = new byte[13];
        System.arraycopy(explicit, 0, aad, 0, 8);
        aad[8] = (byte) type;
        aad[9] = (byte) ((recordVersion >> 8) & 0xFF);
        aad[10] = (byte) (recordVersion & 0xFF);
        aad[11] = (byte) ((len >> 8) & 0xFF);
        aad[12] = (byte) (len & 0xFF);
        byte[] out = new byte[8 + len + 16];
        System.arraycopy(explicit, 0, out, 0, 8);
        writeGcm12.encrypt(nonce, aad, 0, 13, data, off, len, out, 8);
        writeSeq++;
        return out;
    }

    private byte[] decryptRecordGcm(int type, byte[] data) throws IOException {
        if (data.length < 24) {
            throw new IOException("TLS GCM 记录过短");
        }
        int len = data.length - 8 - 16;
        byte[] explicit = slice(data, 0, 8);
        byte[] nonce = new byte[12];
        System.arraycopy(serverGcmSalt, 0, nonce, 0, 4);
        System.arraycopy(explicit, 0, nonce, 4, 8);
        byte[] aad = new byte[13];
        for (int i = 0; i < 8; i++) {
            aad[7 - i] = (byte) (readSeq >>> (8 * i));
        }
        aad[8] = (byte) type;
        aad[9] = (byte) ((recordVersion >> 8) & 0xFF);
        aad[10] = (byte) (recordVersion & 0xFF);
        aad[11] = (byte) ((len >> 8) & 0xFF);
        aad[12] = (byte) (len & 0xFF);
        byte[] plain = new byte[len];
        if (!readGcm12.decrypt(nonce, aad, 0, 13, data, 8, len, plain, 0)) {
            throw new IOException("TLS GCM 记录认证失败");
        }
        readSeq++;
        return plain;
    }

    private void readRecordRaw() throws IOException {
        if (tls13) {
            readRecordRaw13();
            return;
        }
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
        appendHs(data, data.length);
    }

    private void appendHs(byte[] data, int n) {
        if (hsLen + n > hsStore.length) {
            byte[] bigger = new byte[Math.max(hsStore.length * 2, hsLen + n)];
            System.arraycopy(hsStore, 0, bigger, 0, hsLen);
            hsStore = bigger;
        }
        System.arraycopy(data, 0, hsStore, hsLen, n);
        hsLen += n;
    }

    private byte[] nextHandshake() throws IOException {
        while (true) {
            if (hsLen >= 4) {
                int bodyLen = ((hsStore[1] & 0xFF) << 16) | ((hsStore[2] & 0xFF) << 8) | (hsStore[3] & 0xFF);
                if (hsLen >= 4 + bodyLen) {
                    return takeBuffered();
                }
            }
            readRecordRaw();
            if (eof) {
                throw new IOException("握手期间连接被关闭");
            }
        }
    }

    /** 从缓冲里取出一条完整握手消息并记入 transcript */
    private byte[] takeBuffered() {
        int bodyLen = ((hsStore[1] & 0xFF) << 16) | ((hsStore[2] & 0xFF) << 8) | (hsStore[3] & 0xFF);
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

    // ---------------- TLS 1.3 ----------------

    private void checkValidity(byte[] leaf) throws IOException {
        long[] v = TlsCert.validity(leaf);
        long now = System.currentTimeMillis() / 1000L;
        if (now < v[0] || now > v[1]) {
            throw new IOException("证书不在有效期内(now=" + now
                    + ", notBefore=" + v[0] + ", notAfter=" + v[1] + ")");
        }
    }

    private void handshake13() throws IOException {
        if (serverKeyShare == null || serverKeyShare.length != 65 || serverKeyShare[0] != 0x04) {
            throw new IOException("TLS 1.3 ServerHello 缺少 P-256 key_share");
        }
        BigInteger sx = P256.fromBytes(serverKeyShare, 1, 32);
        BigInteger sy = P256.fromBytes(serverKeyShare, 33, 32);
        BigInteger[] shared = P256.sharedPoint(keySharePriv, new BigInteger[] { sx, sy });
        if (shared == null) {
            throw new IOException("ECDH 共享点为无穷远");
        }
        byte[] sharedSecret = P256.toBytes(shared[0], 32);

        byte[] zeros = new byte[32];
        byte[] emptyHash = Sha256.digest(new byte[0]);
        byte[] earlySecret;
        if (pskAccepted) {
            if (resume == null || offeredPsk == null) {
                throw new IOException("服务端选择了未提供的 PSK");
            }
            if (suite != resume.suite) {
                throw new IOException("会话恢复套件不一致: 0x" + Integer.toHexString(suite));
            }
            earlySecret = Hkdf.extract(zeros, offeredPsk);
        } else {
            earlySecret = Hkdf.extract(zeros, zeros);
        }
        byte[] derived = Hkdf.expandLabel(earlySecret, "derived", emptyHash, 32);
        hsSecret = Hkdf.extract(derived, sharedSecret);
        byte[] thSh = Sha256.digest(transcript.toByteArray());
        clientHsSecret = Hkdf.expandLabel(hsSecret, "c hs traffic", thSh, 32);
        serverHsSecret = Hkdf.expandLabel(hsSecret, "s hs traffic", thSh, 32);

        install13Keys(
                Hkdf.expandLabel(serverHsSecret, "key", new byte[0], 16),
                Hkdf.expandLabel(serverHsSecret, "iv", new byte[0], 12),
                Hkdf.expandLabel(clientHsSecret, "key", new byte[0], 16),
                Hkdf.expandLabel(clientHsSecret, "iv", new byte[0], 12));

        // EncryptedExtensions
        byte[] ee = expectType(nextHandshake(), 8, "EncryptedExtensions");
        parseEarlyDataExt(ee);
        if (pskAccepted) {
            resumed = true;
        } else {
            // Certificate
            byte[] certMsg = expectType(nextHandshake(), 11, "Certificate");
            byte[] leaf = firstCert13(certMsg);
            checkValidity(leaf);
            if (pinSha256 != null && pinSha256.length() > 0) {
                String got = hex(Sha256.digest(leaf));
                if (!got.equalsIgnoreCase(pinSha256)) {
                    throw new IOException("证书指纹不匹配");
                }
            }
            // CertificateVerify
            byte[] thBeforeCv = Sha256.digest(transcript.toByteArray());
            byte[] cv = expectType(nextHandshake(), 15, "CertificateVerify");
            verifyCertVerify13(cv, leaf, thBeforeCv);
        }

        // server Finished
        byte[] thBeforeFin = Sha256.digest(transcript.toByteArray());
        byte[] fin = expectType(nextHandshake(), 20, "Finished");
        byte[] sfk = Hkdf.expandLabel(serverHsSecret, "finished", new byte[0], 32);
        if (!constantTimeEquals(Hmac.sha256(sfk, thBeforeFin), fin)) {
            throw new IOException("TLS 1.3 服务端 Finished 校验失败");
        }

        // 应用流量密钥
        byte[] derived2 = Hkdf.expandLabel(hsSecret, "derived", emptyHash, 32);
        byte[] masterSecret = Hkdf.extract(derived2, zeros);
        byte[] thApp = Sha256.digest(transcript.toByteArray());
        clientAppSecret = Hkdf.expandLabel(masterSecret, "c ap traffic", thApp, 32);
        serverAppSecret = Hkdf.expandLabel(masterSecret, "s ap traffic", thApp, 32);

        // 0-RTT 被接受:EndOfEarlyData 仍用 0-RTT 密钥加密(RFC 8446 §4.5),
        // 之后切回握手密钥发 Finished
        if (earlyDataSent && earlyDataAccepted) {
            AesGcm hsGcm = writeGcm;
            byte[] hsIv = writeIv13;
            long hsSeq = writeSeq;
            writeGcm = earlyWriteGcm;
            writeIv13 = earlyWriteIv;
            writeSeq = earlyWriteSeq;
            sendHandshake(HT_END_OF_EARLY_DATA, new byte[0]);
            writeGcm = hsGcm;
            writeIv13 = hsIv;
            writeSeq = hsSeq;
        }
        byte[] thFin = Sha256.digest(transcript.toByteArray());
        byte[] cfk = Hkdf.expandLabel(clientHsSecret, "finished", new byte[0], 32);
        sendHandshake(HT_FINISHED, Hmac.sha256(cfk, thFin));
        // resumption_master_secret 覆盖到 client Finished 为止的 transcript
        resumptionMaster = Hkdf.expandLabel(masterSecret, "res master",
                Sha256.digest(transcript.toByteArray()), 32);

        // 切到应用密钥
        install13Keys(
                Hkdf.expandLabel(serverAppSecret, "key", new byte[0], 16),
                Hkdf.expandLabel(serverAppSecret, "iv", new byte[0], 12),
                Hkdf.expandLabel(clientAppSecret, "key", new byte[0], 16),
                Hkdf.expandLabel(clientAppSecret, "iv", new byte[0], 12));
        hsDone13 = true;
    }

    /** EncryptedExtensions 里有没有 early_data(0x002A)扩展 */
    private void parseEarlyDataExt(byte[] ee) throws IOException {
        if (ee.length < 2) {
            return;
        }
        int end = Math.min(ee.length, 2 + (((ee[0] & 0xFF) << 8) | (ee[1] & 0xFF)));
        int p = 2;
        boolean seen = false;
        while (p + 4 <= end) {
            int type = ((ee[p] & 0xFF) << 8) | (ee[p + 1] & 0xFF);
            int len = ((ee[p + 2] & 0xFF) << 8) | (ee[p + 3] & 0xFF);
            p += 4;
            if (type == 0x002A) {
                seen = true;
            }
            p += len;
        }
        if (seen && !earlyDataOffered) {
            throw new IOException("服务端接受了未提供的 0-RTT 数据");
        }
        if (seen && earlyDataOffered) {
            earlyDataAccepted = true;
        }
    }

    /** 应用阶段收到的握手消息:TLS 1.3 的 NewSessionTicket / KeyUpdate */
    private void drain13PostHandshake() throws IOException {
        while (hsLen >= 4) {
            int bodyLen = ((hsStore[1] & 0xFF) << 16) | ((hsStore[2] & 0xFF) << 8) | (hsStore[3] & 0xFF);
            if (hsLen < 4 + bodyLen) {
                return;
            }
            byte[] msg = new byte[4 + bodyLen];
            System.arraycopy(hsStore, 0, msg, 0, 4 + bodyLen);
            System.arraycopy(hsStore, 4 + bodyLen, hsStore, 0, hsLen - 4 - bodyLen);
            hsLen -= 4 + bodyLen;
            int type = msg[0] & 0xFF;
            if (type == HT_NEW_SESSION_TICKET) {
                parseNewSessionTicket(body(msg));
            } else if (type == HT_KEY_UPDATE) {
                if (bodyLen < 1) {
                    throw new IOException("KeyUpdate 消息为空");
                }
                serverAppSecret = Hkdf.expandLabel(serverAppSecret, "traffic upd",
                        new byte[0], 32);
                readGcm = new AesGcm(Hkdf.expandLabel(serverAppSecret, "key", new byte[0], 16));
                readIv13 = Hkdf.expandLabel(serverAppSecret, "iv", new byte[0], 12);
                readSeq = 0;
            }
        }
    }

    private void parseNewSessionTicket(byte[] body) throws IOException {
        if (resumptionMaster == null || body.length < 8) {
            return;
        }
        int p = 0;
        long lifetime = readU32(body, p);
        p += 4;
        long ageAdd = readU32(body, p);
        p += 4;
        int nonceLen = body[p++] & 0xFF;
        if (p + nonceLen + 2 > body.length) {
            throw new IOException("NewSessionTicket 过短");
        }
        byte[] nonce = slice(body, p, nonceLen);
        p += nonceLen;
        int tlen = ((body[p] & 0xFF) << 8) | (body[p + 1] & 0xFF);
        p += 2;
        if (p + tlen > body.length) {
            throw new IOException("NewSessionTicket 长度越界");
        }
        byte[] ticket = slice(body, p, tlen);
        p += tlen;
        int maxEarly = 0;
        if (p + 2 <= body.length) {
            int extLen = ((body[p] & 0xFF) << 8) | (body[p + 1] & 0xFF);
            p += 2;
            int end = Math.min(body.length, p + extLen);
            while (p + 4 <= end) {
                int type = ((body[p] & 0xFF) << 8) | (body[p + 1] & 0xFF);
                int len = ((body[p + 2] & 0xFF) << 8) | (body[p + 3] & 0xFF);
                p += 4;
                if (type == 0x002A && len == 4 && p + 4 <= end) {
                    long m = readU32(body, p);
                    maxEarly = m > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) m;
                }
                p += len;
            }
        }
        TlsSession s = new TlsSession();
        s.host = host;
        s.version = 0x0304;
        s.suite = suite;
        s.ticket = ticket;
        s.lifetime = lifetime;
        s.ageAdd = ageAdd;
        s.receivedAt = System.currentTimeMillis();
        s.psk = Hkdf.expandLabel(resumptionMaster, "resumption", nonce, 32);
        s.maxEarlyData = maxEarly;
        TlsSessionCache.put(host, s);
    }

    private static byte[] expectType(byte[] msg, int type, String what) throws IOException {
        if ((msg[0] & 0xFF) != type) {
            throw new IOException("期望 " + what + "(类型 " + type + "),收到类型 " + (msg[0] & 0xFF));
        }
        return body(msg);
    }

    private void install13Keys(byte[] rk, byte[] riv, byte[] wk, byte[] wiv) {
        readGcm = new AesGcm(rk);
        readIv13 = riv;
        writeGcm = new AesGcm(wk);
        writeIv13 = wiv;
        readSeq = 0;
        writeSeq = 0;
    }

    private static byte[] nonce13(byte[] iv, long seq) {
        byte[] n = new byte[12];
        System.arraycopy(iv, 0, n, 0, 12);
        for (int i = 0; i < 8; i++) {
            n[11 - i] ^= (byte) (seq >>> (8 * i));
        }
        return n;
    }

    private void writeRecord13(int type, byte[] data, int off, int len) throws IOException {
        byte[] inner = new byte[len + 1];
        System.arraycopy(data, off, inner, 0, len);
        inner[len] = (byte) type;
        int cipherLen = inner.length + 16;
        byte[] hdr = new byte[5];
        hdr[0] = CT_APP;
        hdr[1] = 0x03;
        hdr[2] = 0x03;
        hdr[3] = (byte) ((cipherLen >> 8) & 0xFF);
        hdr[4] = (byte) (cipherLen & 0xFF);
        byte[] out = new byte[cipherLen];
        writeGcm.encrypt(nonce13(writeIv13, writeSeq), hdr, 0, 5, inner, 0, inner.length, out, 0);
        rawOut.write(hdr);
        rawOut.write(out);
        rawOut.flush();
        writeSeq++;
    }

    private void readRecordRaw13() throws IOException {
        byte[] hdr = new byte[5];
        readFully(hdr, 0, 5);
        int type = hdr[0] & 0xFF;
        int len = ((hdr[3] & 0xFF) << 8) | (hdr[4] & 0xFF);
        if (len > 18432) {
            throw new IOException("TLS 1.3 记录过大");
        }
        byte[] data = new byte[len];
        readFully(data, 0, len);
        if (type == CT_CCS) {
            return;
        }
        if (type != CT_APP) {
            throw new IOException("TLS 1.3 外层记录类型非法 " + type);
        }
        if (len < 17) {
            throw new IOException("TLS 1.3 记录过短");
        }
        byte[] plain = new byte[len - 16];
        if (!readGcm.decrypt(nonce13(readIv13, readSeq), hdr, 0, 5, data, 0, plain.length, plain, 0)) {
            throw new IOException("TLS 1.3 记录认证失败");
        }
        readSeq++;
        int last = plain.length - 1;
        while (last >= 0 && plain[last] == 0) {
            last--;
        }
        if (last < 0) {
            return;
        }
        int innerType = plain[last] & 0xFF;
        int contentLen = last;
        if (innerType == CT_HS) {
            appendHs(plain, contentLen);
            if (hsDone13) {
                drain13PostHandshake();
            }
        } else if (innerType == CT_ALERT) {
            if (contentLen >= 2 && plain[1] == 0) {
                eof = true;
            } else {
                throw new IOException("TLS 1.3 alert: " + describeAlert(plain));
            }
        } else if (innerType == CT_APP) {
            recData = slice(plain, 0, contentLen);
            recOff = 0;
            recEnd = contentLen;
        }
    }

    private static byte[] firstCert13(byte[] body) throws IOException {
        int p = 0;
        int ctxLen = body[p++] & 0xFF;
        p += ctxLen;
        if (p + 3 > body.length) {
            throw new IOException("TLS 1.3 Certificate 过短");
        }
        int listLen = ((body[p] & 0xFF) << 16) | ((body[p + 1] & 0xFF) << 8) | (body[p + 2] & 0xFF);
        p += 3;
        if (listLen <= 0 || p + 3 > body.length) {
            throw new IOException("TLS 1.3 Certificate 为空");
        }
        int clen = ((body[p] & 0xFF) << 16) | ((body[p + 1] & 0xFF) << 8) | (body[p + 2] & 0xFF);
        p += 3;
        if (clen <= 0 || p + clen > body.length) {
            throw new IOException("TLS 1.3 证书长度越界");
        }
        byte[] c = new byte[clen];
        System.arraycopy(body, p, c, 0, clen);
        return c;
    }

    private static final byte[] CERT_VERIFY_CONTEXT = ascii("TLS 1.3, server CertificateVerify");

    private static byte[] ascii(String s) {
        byte[] r = new byte[s.length()];
        for (int i = 0; i < s.length(); i++) {
            r[i] = (byte) s.charAt(i);
        }
        return r;
    }

    private static void verifyCertVerify13(byte[] cv, byte[] leaf, byte[] thBeforeCv) throws IOException {
        if (cv.length < 4) {
            throw new IOException("CertificateVerify 过短");
        }
        int scheme = ((cv[0] & 0xFF) << 8) | (cv[1] & 0xFF);
        int slen = ((cv[2] & 0xFF) << 8) | (cv[3] & 0xFF);
        if (4 + slen > cv.length) {
            throw new IOException("CertificateVerify 签名越界");
        }
        byte[] sig = slice(cv, 4, slen);

        byte[] content = new byte[64 + CERT_VERIFY_CONTEXT.length + 1 + thBeforeCv.length];
        int o = 0;
        for (int i = 0; i < 64; i++) {
            content[o++] = 0x20;
        }
        System.arraycopy(CERT_VERIFY_CONTEXT, 0, content, o, CERT_VERIFY_CONTEXT.length);
        o += CERT_VERIFY_CONTEXT.length;
        content[o++] = 0;
        System.arraycopy(thBeforeCv, 0, content, o, thBeforeCv.length);

        if (scheme == 0x0804) {
            TlsCert.RsaKey rsa = TlsCert.rsaPublicKey(leaf);
            if (!Pss.verify(rsa, sig, content)) {
                throw new IOException("CertificateVerify(PSS) 验签失败");
            }
            return;
        }
        if (scheme == 0x0403) {
            BigInteger[] ec = TlsCert.ecPublicKey(leaf);
            if (!Ecdsa.verify(Sha256.digest(content), sig, ec[0], ec[1])) {
                throw new IOException("CertificateVerify(ECDSA) 验签失败");
            }
            return;
        }
        throw new IOException("不支持的 CertificateVerify 签名算法 0x" + Integer.toHexString(scheme));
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
        RandomBytes.fill(rnd, r);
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

    /** ServerKeyExchange 的签名校验:RSA(PKCS#1 v1.5 / PSS / 1.0 老式)与 ECDSA */
    private boolean verifySkeSig(byte[] signed, byte[] sig, int hashAlg, int sigAlg,
                                 byte[] leaf, TlsCert.RsaKey rsa) throws IOException {
        if (sigAlg == 3) {
            BigInteger[] ec = TlsCert.ecPublicKey(leaf);
            byte[] hash;
            if (hashAlg == 4) {
                hash = Sha256.digest(signed);
            } else if (hashAlg == 2) {
                hash = Sha1.digest(signed);
            } else {
                return false;
            }
            return Ecdsa.verify(hash, sig, ec[0], ec[1]);
        }
        if (rsa == null) {
            return false;
        }
        if (recordVersion < 0x0303 && sigAlg == 1) {
            // TLS 1.0/1.1 的老式 RSA 签名:PKCS#1 v1.5 填充里直接放
            // MD5||SHA1(36 字节),没有 DigestInfo 结构
            return verifyLegacyRsa(rsa, sig, signed);
        }
        if (sigAlg == 4) {
            // rsa_pss_rsae_sha256(0x0804):TLS 1.2 里服务端也可能选这个
            return Pss.verify(rsa, sig, signed);
        }
        if (sigAlg == 1) {
            boolean ok = verifyRsa(rsa, sig, signed, hashAlg);
            if (!ok && hashAlg == 2) {
                // 有些实现对 TLS 1.0/1.1 的 SKE 仍用 SHA-256 签名
                ok = verifyRsa(rsa, sig, signed, 4);
            }
            return ok;
        }
        return false;
    }

    /** TLS 1.0/1.1 的老式 RSA 签名:EM = 00 01 FF..FF 00 || MD5(msg) || SHA1(msg) */
    private static boolean verifyLegacyRsa(TlsCert.RsaKey key, byte[] sig, byte[] data) {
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
        byte[] md5 = Md5.digest(data);
        byte[] sha1 = Sha1.digest(data);
        byte[] hash = new byte[36];
        System.arraycopy(md5, 0, hash, 0, 16);
        System.arraycopy(sha1, 0, hash, 16, 20);
        if (em.length - i != hash.length) {
            return false;
        }
        for (int j = 0; j < hash.length; j++) {
            if (em[i + j] != hash[j]) {
                return false;
            }
        }
        return true;
    }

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
