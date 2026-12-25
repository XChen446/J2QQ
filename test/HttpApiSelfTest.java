import com.qq.client.BuildInfo;
import com.qq.client.net.Json;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.HttpApi;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Hashtable;

/**
 * HttpApi 的纯 HTTP 自测:请求格式、定长/chunked 响应、大数组流式消费、
 * retcode/HTTP 错误、keep-alive 与 basePath。
 * TLS 由 TlsSelfTest 覆盖,这里只喂裸流。
 */
public class HttpApiSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testRequestAndResponse();
        testChunkedStreaming();
        testErrors();
        testKeepAliveAndBasePath();
        testRetryPolicy();
        testProfileActions();
        testMessageLookupActions();

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        System.exit(failed > 0 ? 1 : 0);
    }

    // ---------------- 用例 ----------------

    private static void testRequestAndResponse() throws Exception {
        System.out.println("[1] 请求格式 + 定长响应");
        final ServerSocket ss = new ServerSocket(0);
        final String[] reqLine = new String[1];
        final Hashtable[] req = new Hashtable[1];
        Thread server = new Thread(new Runnable() {
            public void run() {
                try (Socket s = ss.accept()) {
                    req[0] = readRequest(s.getInputStream());
                    reqLine[0] = (String) req[0].get("request");
                    byte[] body = "{\"status\":\"ok\",\"retcode\":0,\"data\":{\"user_id\":123,\"nickname\":\"n\"}}".getBytes("UTF-8");
                    writeFixed(s.getOutputStream(), 200, body);
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        });
        server.start();
        Socket sock = new Socket("127.0.0.1", ss.getLocalPort());
        final Object[] data = new Object[1];
        final boolean[] ok = new boolean[1];
        final String[] msg = new String[1];
        boolean keep = HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                "localhost", ss.getLocalPort(), "", "get_login_info", "{}", "tok-1",
                new Api.Sink() {
                    public void consume(Json.Reader r) throws IOException {
                        data[0] = r.parseValue();
                    }

                    public void done(boolean good, String why) {
                        ok[0] = good;
                        msg[0] = why;
                    }
                });
        sock.close();
        ss.close();
        server.join(2000);

        check("请求行是 POST /get_login_info", "POST /get_login_info HTTP/1.1".equals(reqLine[0]));
        check("Authorization 头", "Bearer tok-1".equals(req[0].get("authorization")));
        check("User-Agent 头",
                ("J2QQ/" + BuildInfo.VERSION + " (J2ME; CLDC-1.1)").equals(req[0].get("user-agent")));
        check("Content-Type 头", "application/json".equals(req[0].get("content-type")));
        check("请求体是参数对象", "{}".equals(req[0].get("body")));
        check("Content-Length 正确", "2".equals(req[0].get("content-length")));
        check("keep-alive = true", keep);
        check("done(ok)", ok[0] && msg[0].length() == 0);
        check("data.user_id = 123", Json.lng(data[0], "user_id") == 123);
    }

    private static void testChunkedStreaming() throws Exception {
        System.out.println("[2] chunked 大数组流式消费");
        final ServerSocket ss = new ServerSocket(0);
        final StringBuffer json = new StringBuffer();
        json.append("{\"status\":\"ok\",\"retcode\":0,\"data\":[");
        for (int i = 0; i < 500; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"user_id\":").append(1000 + i).append(",\"nickname\":\"u").append(i).append("\"}");
        }
        json.append("]}");
        Thread server = new Thread(new Runnable() {
            public void run() {
                try (Socket s = ss.accept()) {
                    readRequest(s.getInputStream());
                    writeChunked(s.getOutputStream(), json.toString(), 37);
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        });
        server.start();
        Socket sock = new Socket("127.0.0.1", ss.getLocalPort());
        final int[] count = new int[1];
        final boolean[] ok = new boolean[1];
        boolean keep = HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                "localhost", ss.getLocalPort(), "", "get_friend_list", "{}", "",
                new Api.Sink() {
                    public void consume(Json.Reader r) throws IOException {
                        r.streamArray(new Json.ArrayVisitor() {
                            public void onElement(Object v) throws IOException {
                                if (Json.lng(v, "user_id") != 0) {
                                    count[0]++;
                                }
                            }
                        });
                    }

                    public void done(boolean good, String why) {
                        ok[0] = good;
                    }
                });
        sock.close();
        ss.close();
        server.join(2000);
        check("流式元素 = 500", count[0] == 500);
        check("chunked 解析完成", ok[0]);
        check("chunked 可复用连接", keep);
    }

    private static void testErrors() throws Exception {
        System.out.println("[3] retcode 失败 / HTTP 错误");
        final ServerSocket ss = new ServerSocket(0);
        Thread server = new Thread(new Runnable() {
            public void run() {
                try (Socket s = ss.accept()) {
                    readRequest(s.getInputStream());
                    byte[] body = "{\"status\":\"failed\",\"retcode\":100,\"msg\":\"nope\"}".getBytes("UTF-8");
                    writeFixed(s.getOutputStream(), 200, body);
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        });
        server.start();
        Socket sock = new Socket("127.0.0.1", ss.getLocalPort());
        final boolean[] ok = new boolean[1];
        final String[] msg = new String[1];
        HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                "localhost", ss.getLocalPort(), "", "get_status", "{}", "",
                new Api.Sink() {
                    public void consume(Json.Reader r) throws IOException {
                        r.parseValue();
                    }

                    public void done(boolean good, String why) {
                        ok[0] = good;
                        msg[0] = why;
                    }
                });
        sock.close();
        ss.close();
        server.join(2000);
        check("retcode!=0 -> done(false)", !ok[0]);
        check("错误信息保留 msg", "nope".equals(msg[0]));

        final ServerSocket ss2 = new ServerSocket(0);
        Thread server2 = new Thread(new Runnable() {
            public void run() {
                try (Socket s = ss2.accept()) {
                    readRequest(s.getInputStream());
                    writeFixed(s.getOutputStream(), 401, "denied".getBytes("UTF-8"));
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        });
        server2.start();
        Socket sock2 = new Socket("127.0.0.1", ss2.getLocalPort());
        final boolean[] ok2 = new boolean[1];
        final String[] msg2 = new String[1];
        boolean keep = HttpApi.exchange(sock2.getInputStream(), sock2.getOutputStream(),
                "localhost", ss2.getLocalPort(), "", "get_status", "{}", "",
                new Api.Sink() {
                    public void consume(Json.Reader r) throws IOException {
                        r.parseValue();
                    }

                    public void done(boolean good, String why) {
                        ok2[0] = good;
                        msg2[0] = why;
                    }
                });
        sock2.close();
        ss2.close();
        server2.join(2000);
        check("HTTP 401 -> done(false)", !ok2[0]);
        check("401 原因带状态码", msg2[0].indexOf("401") >= 0);
        check("401 不复用连接", !keep);
    }

    private static void testKeepAliveAndBasePath() throws Exception {
        System.out.println("[4] keep-alive + 路径前缀");
        final ServerSocket ss = new ServerSocket(0);
        final String[] lines = new String[2];
        Thread server = new Thread(new Runnable() {
            public void run() {
                try (Socket s = ss.accept()) {
                    lines[0] = (String) readRequest(s.getInputStream()).get("request");
                    byte[] body = "{\"status\":\"ok\",\"retcode\":0,\"data\":{}}".getBytes("UTF-8");
                    writeFixed(s.getOutputStream(), 200, body);
                    lines[1] = (String) readRequest(s.getInputStream()).get("request");
                    writeFixed(s.getOutputStream(), 200, body);
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        });
        server.start();
        Socket sock = new Socket("127.0.0.1", ss.getLocalPort());
        Api.Sink sink = new Api.Sink() {
            public void consume(Json.Reader r) throws IOException {
                r.parseValue();
            }

            public void done(boolean good, String why) {
            }
        };
        boolean k1 = HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                "localhost", ss.getLocalPort(), "/onebot", "get_status", "{}", "", sink);
        boolean k2 = HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                "localhost", ss.getLocalPort(), "/onebot", "get_status", "{}", "", sink);
        sock.close();
        ss.close();
        server.join(2000);
        check("第一次请求走 /onebot", "POST /onebot/get_status HTTP/1.1".equals(lines[0]));
        check("第二次复用同一连接", "POST /onebot/get_status HTTP/1.1".equals(lines[1]));
        check("两次都 keep-alive", k1 && k2);
    }

    // ---------------- 假服务器 ----------------

    private static Hashtable readRequest(InputStream in) throws IOException {
        Hashtable h = new Hashtable();
        String line = readLine(in);
        h.put("request", line == null ? "" : line);
        int len = 0;
        while (true) {
            line = readLine(in);
            if (line == null || line.length() == 0) {
                break;
            }
            int c = line.indexOf(':');
            if (c > 0) {
                String k = line.substring(0, c).trim().toLowerCase();
                String v = line.substring(c + 1).trim();
                h.put(k, v);
                if ("content-length".equals(k)) {
                    len = Integer.parseInt(v);
                }
            }
        }
        byte[] b = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) {
                break;
            }
            off += n;
        }
        h.put("body", new String(b, 0, off, "UTF-8"));
        return h;
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuffer sb = new StringBuffer();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') {
                int n = sb.length();
                if (n > 0 && sb.charAt(n - 1) == '\r') {
                    sb.setLength(n - 1);
                }
                return sb.toString();
            }
            sb.append((char) c);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void writeFixed(OutputStream out, int code, byte[] body) throws IOException {
        String head = "HTTP/1.1 " + code + " X\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: keep-alive\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static void writeChunked(OutputStream out, String json, int chunkSize) throws IOException {
        out.write(("HTTP/1.1 200 OK\r\n"
                + "Content-Type: application/json\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "Connection: keep-alive\r\n\r\n").getBytes("UTF-8"));
        byte[] b = json.getBytes("UTF-8");
        int off = 0;
        while (off < b.length) {
            int n = Math.min(chunkSize, b.length - off);
            out.write(Integer.toHexString(n).getBytes("UTF-8"));
            out.write("\r\n".getBytes("UTF-8"));
            out.write(b, off, n);
            out.write("\r\n".getBytes("UTF-8"));
            off += n;
        }
        out.write("0\r\n\r\n".getBytes("UTF-8"));
        out.flush();
    }

    private static void testRetryPolicy() {
        System.out.println("[5] 退避策略");
        check("第 1 次退避 3s", HttpApi.retryDelayMs(0) == 3000);
        check("第 2 次退避 5s", HttpApi.retryDelayMs(1) == 5000);
        check("第 3 次退避 10s", HttpApi.retryDelayMs(2) == 10000);
        check("第 4 次不再重试", HttpApi.retryDelayMs(3) < 0);
        check("429 可重试", HttpApi.isRetryableStatus(429));
        check("503 可重试", HttpApi.isRetryableStatus(503));
        check("401 不重试", !HttpApi.isRetryableStatus(401));
        check("403 可重试(CF 边缘)", HttpApi.isRetryableStatus(403));
        check("404 不重试", !HttpApi.isRetryableStatus(404));
    }

    private static void testProfileActions() throws Exception {
        System.out.println("[6] 群成员 / 群文件 / 名片赞动作");
        final ServerSocket ss = new ServerSocket(0);
        final String[] lines = new String[4];
        final String[] bodies = new String[4];
        Thread server = new Thread(new Runnable() {
            public void run() {
                try (Socket s = ss.accept()) {
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    for (int i = 0; i < 4; i++) {
                        Hashtable req = readRequest(in);
                        lines[i] = (String) req.get("request");
                        bodies[i] = (String) req.get("body");
                        String data;
                        if (i == 0) {
                            data = "{\"status\":\"ok\",\"retcode\":0,\"data\":[]}";
                        } else if (i == 1) {
                            data = "{\"status\":\"ok\",\"retcode\":0,"
                                    + "\"data\":{\"user_id\":42}}";
                        } else if (i == 2) {
                            data = "{\"status\":\"ok\",\"retcode\":0,"
                                    + "\"data\":{\"file_count\":3}}";
                        } else {
                            data = "{\"status\":\"ok\",\"retcode\":0,"
                                    + "\"data\":{\"voteInfo\":{\"total_count\":7}}}";
                        }
                        writeFixed(out, 200, data.getBytes("UTF-8"));
                    }
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        });
        server.start();
        Socket sock = new Socket("127.0.0.1", ss.getLocalPort());
        final boolean[] ok = new boolean[4];
        final String[] actions = { "get_group_member_list", "get_group_member_info",
                "get_group_file_system_info", "get_profile_like" };
        Hashtable[] params = new Hashtable[4];
        params[0] = HttpApi.getGroupMemberListParams(300000001L);
        params[1] = HttpApi.getGroupMemberInfoParams(300000001L, 42L);
        params[2] = HttpApi.getGroupFileSystemInfoParams(300000001L);
        params[3] = HttpApi.getProfileLikeParams(42L);
        for (int i = 0; i < 4; i++) {
            final int index = i;
            HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                    "localhost", ss.getLocalPort(), "", actions[i],
                    Json.stringify(params[i]), "", new Api.Sink() {
                        public void consume(Json.Reader r) throws IOException {
                            r.parseValue();
                        }

                        public void done(boolean good, String why) {
                            ok[index] = good;
                        }
                    });
        }
        sock.close();
        ss.close();
        server.join(2000);
        check("get_group_member_list 请求行",
                "POST /get_group_member_list HTTP/1.1".equals(lines[0]));
        check("成员列表带 group_id",
                bodies[0] != null && bodies[0].indexOf("\"group_id\":300000001") >= 0);
        check("get_group_member_info 请求行",
                "POST /get_group_member_info HTTP/1.1".equals(lines[1]));
        check("成员详情带 group_id/user_id",
                bodies[1] != null && bodies[1].indexOf("\"group_id\":300000001") >= 0
                        && bodies[1].indexOf("\"user_id\":42") >= 0);
        check("get_group_file_system_info 请求行",
                "POST /get_group_file_system_info HTTP/1.1".equals(lines[2]));
        check("群文件统计带 group_id",
                bodies[2] != null && bodies[2].indexOf("\"group_id\":300000001") >= 0);
        check("get_profile_like 请求行",
                "POST /get_profile_like HTTP/1.1".equals(lines[3]));
        check("名片赞带 user_id",
                bodies[3] != null && bodies[3].indexOf("\"user_id\":42") >= 0);
        check("四个扩展动作都成功", ok[0] && ok[1] && ok[2] && ok[3]);
    }

    private static void testMessageLookupActions() throws Exception {
        System.out.println("[7] get_msg / get_forward_msg 动作");
        final ServerSocket ss = new ServerSocket(0);
        final String[] lines = new String[2];
        final String[] bodies = new String[2];
        Thread server = new Thread(new Runnable() {
            public void run() {
                try (Socket s = ss.accept()) {
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    for (int i = 0; i < 2; i++) {
                        Hashtable req = readRequest(in);
                        lines[i] = (String) req.get("request");
                        bodies[i] = (String) req.get("body");
                        String data = i == 0
                                ? "{\"status\":\"ok\",\"retcode\":0,\"data\":{\"message_id\":42,\"message\":[]}}"
                                : "{\"status\":\"ok\",\"retcode\":0,\"data\":{\"messages\":[]}}";
                        writeFixed(out, 200, data.getBytes("UTF-8"));
                    }
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }
        });
        server.start();
        Socket sock = new Socket("127.0.0.1", ss.getLocalPort());
        final boolean[] ok = new boolean[2];
        Hashtable p = HttpApi.getMsgParams("42");
        HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                "localhost", ss.getLocalPort(), "", "get_msg", Json.stringify(p), "",
                new Api.Sink() {
                    public void consume(Json.Reader r) throws IOException {
                        r.parseValue();
                    }

                    public void done(boolean good, String why) {
                        ok[0] = good;
                    }
                });
        Hashtable p2 = HttpApi.getForwardMsgParams("abc");
        HttpApi.exchange(sock.getInputStream(), sock.getOutputStream(),
                "localhost", ss.getLocalPort(), "", "get_forward_msg", Json.stringify(p2), "",
                new Api.Sink() {
                    public void consume(Json.Reader r) throws IOException {
                        r.parseValue();
                    }

                    public void done(boolean good, String why) {
                        ok[1] = good;
                    }
                });
        sock.close();
        ss.close();
        server.join(2000);
        check("get_msg 请求行", "POST /get_msg HTTP/1.1".equals(lines[0]));
        check("get_msg 带 message_id", bodies[0] != null && bodies[0].indexOf("\"message_id\":42") >= 0);
        check("get_forward_msg 请求行", "POST /get_forward_msg HTTP/1.1".equals(lines[1]));
        check("get_forward_msg 带 id", bodies[1] != null && bodies[1].indexOf("\"id\":\"abc\"") >= 0);
        check("两个动作都成功", ok[0] && ok[1]);
        Hashtable rec = HttpApi.getRecordParams("rec-1", "amr");
        check("get_record 带 file", "rec-1".equals(rec.get("file")));
        check("get_record 带 out_format", "amr".equals(rec.get("out_format")));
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
