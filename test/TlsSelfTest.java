import com.qq.client.tls.TlsConnection;
import com.qq.client.tls.TlsSessionCache;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.KeyStore;

/**
 * TLS 客户端自测:对端是 JDK 的 SSLServerSocket(只开 TLS 1.2),用它来验证
 * 我们手写的握手能不能被真正的 TLS 栈接受。
 *
 * 需要先用 keytool 生成一个自签证书(见 test-tls.bat);
 * 客户端不校验证书链,所以自签完全够用。
 */
public class TlsSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        // 必须在创建任何 SSLContext 之前设置:SSLConfiguration 只在初始化时读一次
        java.security.Security.setProperty("jdk.tls.disabledAlgorithms", "SSLv3, RC4, DES");
        System.setProperty("jdk.tls.server.enableSessionTicketExtension", "true");
        String ksPath = args[0];
        String ksPass = args[1];

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(ksPath)) {
            ks.load(in, ksPass.toCharArray());
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, ksPass.toCharArray());
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);

        // ECDSA 测试证书(可选;check.bat 会生成 bin\tls-test-ec.p12)
        KeyManagerFactory kmfEc = null;
        SSLContext ctxEc = null;
        if (args.length > 2 && new File(args[2]).exists()) {
            KeyStore ksEc = KeyStore.getInstance("PKCS12");
            try (FileInputStream in = new FileInputStream(args[2])) {
                ksEc.load(in, ksPass.toCharArray());
            }
            kmfEc = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmfEc.init(ksEc, ksPass.toCharArray());
            ctxEc = SSLContext.getInstance("TLS");
            ctxEc.init(kmfEc.getKeyManagers(), null, null);
        }

        testSuite(ctx, "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256");
        testSuite(ctx, "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA");
        testSuite(ctx, "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256");
        testBigPayload(ctx, "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256");
        if (ctxEc != null) {
            testSuite(ctxEc, "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256");
            testSuite(ctxEc, "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256");
            testSuite(ctxEc, "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA");
        }

        // 版本矩阵(JDK 默认禁用 TLS1.0/1.1,已在 main 开头放行)
        testVersion(kmf, "TLSv1", "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA");
        testVersion(kmf, "TLSv1.1", "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA");
        testVersion(kmf, "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256");
        testVersion(kmf, "TLSv1.3", "TLS_AES_128_GCM_SHA256");
        if (kmfEc != null) {
            testVersion(kmfEc, "TLSv1.1", "TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA");
            testVersion(kmfEc, "TLSv1.2", "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256");
        }

        // 会话恢复(TLS 1.3 PSK ticket / TLS 1.2 session id+ticket)
        testResume(kmf, "TLSv1.3", "TLS_AES_128_GCM_SHA256", "TLS1.3");
        testResume(kmf, "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "TLS1.2");

        // 0-RTT:JDK 的 JSSE 不支持 early data,用 OpenSSL s_server 验证
        testEarlyData(args.length > 3 ? args[3] : null);

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        System.exit(failed > 0 ? 1 : 0);
    }

    private static void testSuite(final SSLContext ctx, final String suite) throws Exception {
        System.out.println("[" + suite + "]");
        final SSLServerSocket ss = (SSLServerSocket) ctx.getServerSocketFactory()
                .createServerSocket(0);
        boolean supported = false;
        for (String s : ss.getSupportedCipherSuites()) {
            if (s.equals(suite)) {
                supported = true;
            }
        }
        if (!supported) {
            System.out.println("  SKIP  JDK 不支持这个套件");
            ss.close();
            return;
        }
        ss.setEnabledProtocols(new String[] { "TLSv1.2" });
        ss.setEnabledCipherSuites(new String[] { suite });
        final int port = ss.getLocalPort();
        final String[] serverError = new String[1];

        Thread server = new Thread(new Runnable() {
            public void run() {
                try (SSLSocket s = (SSLSocket) ss.accept()) {
                    s.setSoTimeout(8000);
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    byte[] buf = new byte[64];
                    int n = in.read(buf);
                    String got = new String(buf, 0, n, "UTF-8");
                    out.write(("echo:" + got).getBytes("UTF-8"));
                    out.flush();
                } catch (Throwable t) {
                    serverError[0] = t.toString();
                }
            }
        });
        server.start();

        Socket sock = new Socket("127.0.0.1", port);
        sock.setSoTimeout(12000);
        try {
            TlsConnection tls = new TlsConnection(sock.getInputStream(),
                    sock.getOutputStream(), "localhost");
            tls.handshake();
            check("握手完成", true);
            OutputStream o = tls.outputStream();
            o.write("ping".getBytes("UTF-8"));
            o.flush();
            InputStream in = tls.inputStream();
            byte[] buf = new byte[64];
            int n = in.read(buf);
            String back = n > 0 ? new String(buf, 0, n, "UTF-8") : "(eof)";
            check("数据往返: " + back, "echo:ping".equals(back));
        } catch (Throwable t) {
            check("握手/数据: " + t, false);
        } finally {
            sock.close();
            ss.close();
        }
        server.join(2000);
        if (serverError[0] != null) {
            System.out.println("  server error: " + serverError[0]);
        }
    }

    /** 按版本跑一次握手 + 数据往返 */
    private static void testVersion(KeyManagerFactory kmf, final String proto,
                                    final String suite) throws Exception {
        System.out.println("[" + proto + " / " + suite + "]");
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        final SSLServerSocket ss = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0);
        ss.setEnabledProtocols(new String[] { proto });
        ss.setEnabledCipherSuites(new String[] { suite });
        final int port = ss.getLocalPort();
        Thread server = new Thread(new Runnable() {
            public void run() {
                try (SSLSocket s = (SSLSocket) ss.accept()) {
                    s.setSoTimeout(8000);
                    InputStream in = s.getInputStream();
                    byte[] b = new byte[64];
                    int n = in.read(b);
                    String got = new String(b, 0, n, "UTF-8");
                    OutputStream o = s.getOutputStream();
                    o.write(("echo:" + got).getBytes("UTF-8"));
                    o.flush();
                } catch (Throwable e) {
                }
            }
        });
        server.start();
        Socket sock = new Socket("127.0.0.1", port);
        sock.setSoTimeout(15000);
        try {
            TlsConnection tls = new TlsConnection(sock.getInputStream(),
                    sock.getOutputStream(), "localhost");
            tls.handshake();
            OutputStream o = tls.outputStream();
            o.write("ping".getBytes("UTF-8"));
            o.flush();
            InputStream in = tls.inputStream();
            byte[] b = new byte[64];
            int n = in.read(b);
            String got = n > 0 ? new String(b, 0, n, "UTF-8") : "(eof)";
            check(proto + " 往返: " + got, "echo:ping".equals(got));
        } catch (Throwable t) {
            check(proto + " 握手: " + t, false);
        } finally {
            sock.close();
            ss.close();
        }
    }

    /** 同一主机连两次:第一次完整握手,第二次应走恢复握手 */
    private static void testResume(KeyManagerFactory kmf, final String proto,
                                   final String suite, final String label) throws Exception {
        System.out.println("[" + proto + " 会话恢复 / " + suite + "]");
        TlsSessionCache.clear();
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        final SSLServerSocket ss = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0);
        ss.setEnabledProtocols(new String[] { proto });
        ss.setEnabledCipherSuites(new String[] { suite });
        final int port = ss.getLocalPort();
        final String[] errors = new String[2];
        Thread server = new Thread(new Runnable() {
            public void run() {
                for (int i = 0; i < 2; i++) {
                    try (SSLSocket s = (SSLSocket) ss.accept()) {
                        s.setSoTimeout(8000);
                        InputStream in = s.getInputStream();
                        OutputStream out = s.getOutputStream();
                        byte[] buf = new byte[64];
                        int n = in.read(buf);
                        String got = n > 0 ? new String(buf, 0, n, "UTF-8") : "";
                        // 留点时间让服务端先把 NewSessionTicket 发出来
                        Thread.sleep(300);
                        out.write(("echo:" + got).getBytes("UTF-8"));
                        out.flush();
                        Thread.sleep(400);
                    } catch (Throwable t) {
                        errors[i] = t.toString();
                    }
                }
            }
        });
        server.start();
        boolean[] resumed = new boolean[2];
        boolean[] roundtrip = new boolean[2];
        for (int i = 0; i < 2; i++) {
            Socket sock = new Socket("127.0.0.1", port);
            sock.setSoTimeout(15000);
            try {
                TlsConnection tls = new TlsConnection(sock.getInputStream(),
                        sock.getOutputStream(), "localhost");
                tls.handshake();
                resumed[i] = tls.isResumed();
                OutputStream o = tls.outputStream();
                o.write("ping".getBytes("UTF-8"));
                o.flush();
                InputStream in = tls.inputStream();
                byte[] buf = new byte[64];
                int n = in.read(buf);
                roundtrip[i] = n > 0
                        && "echo:ping".equals(new String(buf, 0, n, "UTF-8"));
                // 把可能晚到的 NewSessionTicket 读完再关(服务端 400ms 后关连接)
                sock.setSoTimeout(800);
                try {
                    while (in.read(buf) >= 0) {
                        // 读到 EOF
                    }
                } catch (java.io.IOException ignored) {
                    // 服务端直接关连接也算读完
                }
            } catch (Throwable t) {
                check(label + " 连接" + (i + 1) + ": " + t, false);
            } finally {
                sock.close();
            }
        }
        server.join(3000);
        if (errors[0] != null) {
            System.out.println("  server1 error: " + errors[0]);
        }
        if (errors[1] != null) {
            System.out.println("  server2 error: " + errors[1]);
        }
        ss.close();
        check(label + " 第一次完整握手", !resumed[0]);
        check(label + " 第二次恢复成功", resumed[1]);
        check(label + " 两次数据往返", roundtrip[0] && roundtrip[1]);
    }

    /** TLS 1.3 0-RTT:第一次拿 ticket,第二次把 HTTP 请求当 early data 发出去 */
    private static void testEarlyData(String opensslPath) throws Exception {
        System.out.println("[TLS 1.3 0-RTT early data / OpenSSL s_server]");
        if (opensslPath == null || opensslPath.length() == 0 || !new File(opensslPath).isFile()) {
            System.out.println("  SKIP  未找到 openssl");
            return;
        }
        TlsSessionCache.clear();
        File dir = new File("bin");
        File cert = new File(dir, "tls-early-cert.pem");
        File key = new File(dir, "tls-early-key.pem");
        // 每次都重新生成:自签证书只有 2 天有效期,复用旧文件会让 check.bat 隔天莫名失败。
        cert.delete();
        key.delete();
        Process gen = new ProcessBuilder(opensslPath, "req", "-x509", "-newkey", "rsa:2048",
                "-keyout", key.getPath(), "-out", cert.getPath(), "-days", "2",
                "-nodes", "-subj", "/CN=localhost").redirectErrorStream(true)
                .redirectOutput(new File("bin/tls-early-keygen.log")).start();
        if (gen.waitFor() != 0 || !cert.isFile() || !key.isFile()) {
            throw new IOException("生成 0-RTT 测试证书失败");
        }
        ServerSocket probe = new ServerSocket(0);
        final int port = probe.getLocalPort();
        probe.close();
        ProcessBuilder pb = new ProcessBuilder(opensslPath, "s_server",
                "-accept", "127.0.0.1:" + port, "-cert", cert.getPath(), "-key", key.getPath(),
                "-tls1_3", "-www", "-early_data", "-max_early_data", "16384");
        pb.redirectErrorStream(true);
        pb.redirectOutput(new File("bin/tls-early-server.log"));
        Process server = pb.start();
        try {
            Thread.sleep(1000);
            String first = httpRound(port, null, null);
            check("0-RTT 第一次完整握手拿到响应",
                    first != null && first.indexOf("HTTP/1.0 200") >= 0);
            boolean[] accepted = new boolean[1];
            String second = httpRound(port, "GET / HTTP/1.0\r\n\r\n".getBytes("UTF-8"), accepted);
            check("0-RTT early data 被接受", accepted[0]);
            check("0-RTT 用 early data 的请求拿到响应",
                    second != null && second.indexOf("HTTP/1.0 200") >= 0);
        } finally {
            server.destroyForcibly();
        }
    }

    /** 一轮 HTTP 请求;early 非空时把它作为 0-RTT 数据发送 */
    private static String httpRound(int port, byte[] early, boolean[] acceptedOut) throws Exception {
        Socket sock = new Socket("127.0.0.1", port);
        sock.setSoTimeout(12000);
        try {
            TlsConnection tls = new TlsConnection(sock.getInputStream(),
                    sock.getOutputStream(), "localhost");
            if (early != null) {
                tls.setEarlyData(early);
            }
            tls.handshake();
            boolean accepted = tls.isEarlyDataAccepted();
            if (acceptedOut != null) {
                acceptedOut[0] = accepted;
            }
            if (early == null || !accepted) {
                // 完整请求(没被接受时 0-RTT 数据需要重发)
                tls.outputStream().write(early != null ? early
                        : "GET / HTTP/1.0\r\n\r\n".getBytes("UTF-8"));
                tls.outputStream().flush();
            }
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            InputStream in = tls.inputStream();
            byte[] b = new byte[1024];
            try {
                int n;
                while ((n = in.read(b)) >= 0) {
                    buf.write(b, 0, n);
                    if (buf.size() > 8192) {
                        break;
                    }
                }
            } catch (java.io.IOException ignored) {
                // s_server 可能不发 close_notify 直接关连接
            }
            String s = new String(buf.toByteArray(), "UTF-8");
            System.out.println("  [resumed=" + tls.isResumed() + " earlyAccepted=" + accepted
                    + " bytes=" + buf.size() + "]");
            return s;
        } finally {
            sock.close();
        }
    }

    /** 大载荷要跨多个 TLS 记录(>16KB 记录上限),顺带压一下分片重组 */
    private static void testBigPayload(final SSLContext ctx, final String suite) throws Exception {
        System.out.println("[" + suite + " + 大载荷]");
        final SSLServerSocket ss = (SSLServerSocket) ctx.getServerSocketFactory()
                .createServerSocket(0);
        ss.setEnabledProtocols(new String[] { "TLSv1.2" });
        ss.setEnabledCipherSuites(new String[] { suite });
        final int port = ss.getLocalPort();
        final byte[] payload = new byte[50000];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) ('a' + (i % 26));
        }
        final int[] received = new int[1];

        Thread server = new Thread(new Runnable() {
            public void run() {
                try (SSLSocket s = (SSLSocket) ss.accept()) {
                    s.setSoTimeout(8000);
                    InputStream in = s.getInputStream();
                    int total = 0;
                    byte[] buf = new byte[8192];
                    int n;
                    while (total < payload.length && (n = in.read(buf)) > 0) {
                        total += n;
                    }
                    received[0] = total;
                } catch (Throwable t) {
                    System.out.println("  server error: " + t);
                }
            }
        });
        server.start();

        Socket sock = new Socket("127.0.0.1", port);
        sock.setSoTimeout(15000);
        try {
            TlsConnection tls = new TlsConnection(sock.getInputStream(),
                    sock.getOutputStream(), "localhost");
            tls.handshake();
            OutputStream o = tls.outputStream();
            o.write(payload);
            o.flush();
            Thread.sleep(1200);
            check("服务端收到 " + received[0] + " / " + payload.length + " 字节",
                    received[0] == payload.length);
        } catch (Throwable t) {
            check("大载荷: " + t, false);
        } finally {
            sock.close();
            ss.close();
        }
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name);
        }
    }
}
