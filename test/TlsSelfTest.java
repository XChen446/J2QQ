import com.qq.client.tls.TlsConnection;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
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

        testSuite(ctx, "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256");
        testSuite(ctx, "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA");
        testBigPayload(ctx, "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256");

        // 版本矩阵(JDK 默认禁用 TLS1.0/1.1,已在 main 开头放行)
        testVersion(kmf, "TLSv1", "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA");
        testVersion(kmf, "TLSv1.1", "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA");
        testVersion(kmf, "TLSv1.2", "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA256");
        testVersion(kmf, "TLSv1.3", "TLS_AES_128_GCM_SHA256");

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
