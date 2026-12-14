package com.qq.client;

import java.util.Enumeration;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Display;

import com.qq.client.net.NetThread;
import com.qq.client.net.Protocol;
import com.qq.client.ui.screens.ChatScreen;

/**
 * 会话:持有登录状态、好友列表、待处理请求、聊天窗口,
 * 负责把网络线程收到的协议行调度到 UI 线程。
 */
public class Session {

    // 会话事件(在 UI 线程派发)
    public static final int EVT_LOGIN_OK  = 1;
    public static final int EVT_LOGIN_FAIL = 2;
    public static final int EVT_FL        = 3;   // data: Vector(Friend) 完整好友列表
    public static final int EVT_FR        = 4;   // data: String 请求者
    public static final int EVT_FR_RES    = 5;   // data: Object[]{对方, Integer(1/0)}
    public static final int EVT_SEARCH    = 6;   // data: Object[]{账号, Integer(存在), Integer(在线)}
    public static final int EVT_MSG       = 7;   // data: Object[]{from, to, text, Long(时间戳), String(消息ID)}
    public static final int EVT_PRES      = 8;   // data: Object[]{账号, Integer(状态)}
    public static final int EVT_SYS       = 9;   // data: String 系统提示
    public static final int EVT_BYE       = 10;  // data: String 断开原因
    public static final int EVT_REG_OK    = 11;
    public static final int EVT_REG_FAIL  = 12;  // data: String 原因
    public static final int EVT_RECALL    = 13;  // data: String[]{会话, 消息ID}(桥接 v2)
    public static final int EVT_POKE      = 14;  // data: String[]{会话, 发起者}(桥接 v2)
    public static final int EVT_FEED_BEGIN = 15; // 空间:开始接收动态
    public static final int EVT_FEED       = 16; // data: Object[]{用户, Long(时间), 内容, Long(赞数)}
    public static final int EVT_FEED_END   = 17; // 空间:动态接收完毕
    public static final int EVT_PROF       = 18; // data: Object[]{账号, Integer(状态), Integer(好友数), Long(注册时间), Integer(在线), Integer(是否好友)}
    public static final int EVT_QR_BEGIN   = 20; // 扫码登录:开始接收二维码,data=实例序号字符串
    public static final int EVT_QR_DATA    = 21; // data: String base64 分片
    public static final int EVT_QR_END     = 22; // 扫码登录:二维码接收完毕
    public static final int EVT_QR_DONE    = 23; // data: Object[]{Long QQ号, String token}
    public static final int EVT_QR_WAIT    = 24; // 还没扫码
    public static final int EVT_QR_ERR     = 25; // data: String 原因
    public static final int EVT_QR_BUSY    = 26; // data: String(实例已满等)
    public static final int EVT_SEND_FAIL  = 27; // data: String[]{localId, 原因}

    private final QQMidlet midlet;
    private final Display display;
    private volatile NetThread net;

    public String user = null;                   // 登录后的账号
    public long qq = 0;                          // 桥接模式下的本机 QQ 号,0=私服模式
    public int status = Protocol.ST_OFFLINE;     // 自己的状态
    public boolean demoMode = false;             // 离线演示模式(不连网络)
    public final Vector friends = new Vector();  // Vector(Friend)
    public final Vector pendingRequests = new Vector(); // Vector(String)
    private final Hashtable chats = new Hashtable();    // 好友账号 -> ChatScreen

    public Session(QQMidlet m) {
        midlet = m;
        display = m.getDisplay();
    }

    public QQMidlet getMidlet() {
        return midlet;
    }

    // ---------------- 动作 ----------------

    public void login(String host, int port, String user, String passHash) {
        close();
        pendingUser = user;
        net = new NetThread(this, host, port, user, passHash, false);
        net.start();
    }

    public void register(String host, int port, String user, String passHash) {
        close();
        net = new NetThread(this, host, port, user, passHash, true);
        net.start();
    }

    /** 只建立连接、不登录(扫码登录流程用) */
    public void connectOnly(String host, int port) {
        close();
        net = new NetThread(this, host, port, "", "", false, true);
        net.start();
    }

    /** 连接是否已就绪(可发送) */
    public boolean connected() {
        NetThread n = net;
        return n != null && n.ready();
    }

    /** 用扫码得到的凭证免密登录 */
    public void loginByToken(String host, int port, String token) {
        close();
        net = new NetThread(this, host, port, "", "", false, false, token);
        net.start();
    }

    public void close() {
        if (net != null) {
            net.halt();
            net = null;
        }
    }

    public void send(String line) {
        NetThread n = net;
        if (n != null) {
            try {
                n.send(line);
            } catch (Exception e) {
                n.halt();
            }
        }
    }

    public void sendMsg(String to, String text) {
        sendMsg(to, text, "");
    }

    /** localId 用于桥接模式撤回(私服 v1 会忽略该附加字段) */
    public void sendMsg(String to, String text, String localId) {
        send("SEND|" + Protocol.esc(to) + "|" + Protocol.esc(text) + "|" + localId);
    }

    /** 请求撤回自己发出的消息(localId 为发送时的本地ID,仅桥接版支持) */
    public void sendRecall(String localId) {
        send("RECALL|" + localId);
    }

    /** 发送 QQ 原生表情(桥接模式,服务端转 OneBot face 段) */
    public void sendFace(String to, int faceId) {
        sendMsg(to, "[face]" + faceId);
    }

    /**
     * 发送图片(桥接模式):base64 分块上传,成功返回 true。
     * 上限 900KB,超过直接返回 false。
     */
    public boolean sendImage(String to, byte[] data, String name) {
        if (data == null || data.length == 0 || data.length > 900 * 1024) {
            return false;
        }
        String b64 = Protocol.b64(data, 0, data.length);
        send("IMGBEGIN|" + Protocol.esc(to) + "|" + b64.length() + "|" + Protocol.esc(name));
        int chunk = 700;
        for (int i = 0; i < b64.length(); i += chunk) {
            int end = Math.min(b64.length(), i + chunk);
            send("IMGDATA|" + b64.substring(i, end));
        }
        send("IMGEND");
        return true;
    }

    /** 发布说说(QQ空间) */
    public void sendPost(String text) {
        send("POST|" + Protocol.esc(text));
    }

    /** 拉取动态流;target 为 null 表示我的动态(我+好友),否则某用户的空间 */
    public void sendFeed(String target) {
        if (target == null) {
            send("FEED");
        } else {
            send("FEED|" + Protocol.esc(target));
        }
    }

    /** 点赞某条说说(poster+time 唯一标识一条说说) */
    public void sendLike(String poster, long time) {
        send("LIKE|" + Protocol.esc(poster) + "|" + time);
    }

    /** 请求个人信息 */
    public void sendProf(String target) {
        send("PROF|" + Protocol.esc(target));
    }

    public void setStatus(int st) {
        send("STATUS|" + st);
    }

    public void sendAddFriend(String name) {
        send("ADDF|" + Protocol.esc(name));
    }

    public void sendFrAck(String from, boolean ok) {
        send("FR_ACK|" + Protocol.esc(from) + "|" + (ok ? "1" : "0"));
    }

    public void sendSearch(String name) {
        send("SEARCH|" + Protocol.esc(name));
    }

    public void sendReqFl() {
        send("REQFL");
    }

    public void logout() {
        send("LOGOUT");
    }

    // ---------------- 查询 ----------------

    public Friend getFriend(String name) {
        for (int i = 0; i < friends.size(); i++) {
            Friend f = (Friend) friends.elementAt(i);
            if (f.name.equals(name)) {
                return f;
            }
        }
        return null;
    }

    /** 取得(或创建)与某好友的聊天窗口 */
    public ChatScreen getChat(String friend) {
        ChatScreen c = (ChatScreen) chats.get(friend);
        if (c == null) {
            c = new ChatScreen(friend);
            c.init(midlet.getUI());
            chats.put(friend, c);
        }
        return c;
    }

    public Enumeration chatsElements() {
        return chats.elements();
    }

    public void reset() {
        user = null;
        qq = 0;
        pendingUser = null;
        status = Protocol.ST_OFFLINE;
        friends.removeAllElements();
        pendingRequests.removeAllElements();
        chats.clear();
    }

    /** 网络断线时用:保留聊天记录,重连后历史不丢(显式登出才用 reset()) */
    public void resetKeepChats() {
        user = null;
        qq = 0;
        pendingUser = null;
        status = Protocol.ST_OFFLINE;
        friends.removeAllElements();
        pendingRequests.removeAllElements();
    }

    /** 把所有会话里"发送中"的气泡标为失败(断线时调用) */
    public void markAllPendingFailed() {
        for (Enumeration e = chats.elements(); e.hasMoreElements();) {
            ((ChatScreen) e.nextElement()).markAllPendingFailed();
        }
    }

    // ---------------- 网络线程回调 ----------------

    /** 诊断用:最近一次解析异常 */
    public String lastError = "";
    /** 诊断用:最近一次收到的 FL 原始行(供界面显示) */
    public String lastFlRaw = "";

    /** 网络层错误文本:让登录页用单行状态栏显示出来 */
    public void netErrorText(String text) {
        if (user == null) {
            postEvent(EVT_LOGIN_FAIL, text);
        }
    }

    /** 网络线程收到一行协议;返回 true 表示服务端已主动断开(BYE) */
    public boolean handleLine(String line) {
        lastLine = line == null ? "" : line;
        try {
            return handleLine0(line);
        } catch (Throwable t) {
            String m = t.getClass().getName();
            if (t.getMessage() != null) {
                m = m + ":" + t.getMessage();
            }
            lastError = m;
            return false;
        }
    }

    private boolean handleLine0(String line) {
        String[] p = Protocol.split(line);
        if (p.length == 0) {
            return false;
        }
        String cmd = p[0];
        boolean bye = false;
        if ("LOGIN_OK".equals(cmd)) {
            if (p.length > 2) {
                postEvent(EVT_LOGIN_OK, new Object[] {
                        p.length > 1 ? Protocol.unesc(p[1]) : "",
                        new Long(parseLong(p[2])) });
            } else {
                postEvent(EVT_LOGIN_OK, p.length > 1 ? Protocol.unesc(p[1]) : "");
            }
        } else if ("LOGIN_FAIL".equals(cmd)) {
            postEvent(EVT_LOGIN_FAIL, p.length > 1 ? Protocol.unesc(p[1]) : "登录失败");
        } else if ("REG_OK".equals(cmd)) {
            postEvent(EVT_REG_OK, null);
        } else if ("REG_FAIL".equals(cmd)) {
            postEvent(EVT_REG_FAIL, p.length > 1 ? Protocol.unesc(p[1]) : "注册失败");
        } else if ("FL".equals(cmd)) {
            lastFlRaw = line;
            Vector fl = new Vector();            if (p.length > 1 && p[1].length() > 0) {
                String[] ents = splitSemi(p[1]);
                for (int i = 0; i < ents.length; i++) {
                    int c = ents[i].indexOf(',');
                    if (c < 0) {
                        continue;
                    }
                    // 名字用 unescName:FL 条目里 ',' 和 ';' 已被网关转义成 \c \s
                    Friend f = new Friend(Protocol.unescName(ents[i].substring(0, c)));
                    String rest = ents[i].substring(c + 1);
                    int c2 = rest.indexOf(',');
                    if (c2 < 0) {
                        f.status = parseInt(rest);
                    } else {
                        f.status = parseInt(rest.substring(0, c2));
                        String rest2 = rest.substring(c2 + 1);
                        int c3 = rest2.indexOf(',');
                        if (c3 < 0) {
                            f.kind = parseInt(rest2);
                        } else {
                            f.kind = parseInt(rest2.substring(0, c3));
                            f.qq = parseLong(rest2.substring(c3 + 1));
                        }
                    }
                    fl.addElement(f);
                }
            }
            postEvent(EVT_FL, fl);
        } else if ("FR".equals(cmd)) {
            postEvent(EVT_FR, p.length > 1 ? Protocol.unesc(p[1]) : "");
        } else if ("FR_RES".equals(cmd)) {
            postEvent(EVT_FR_RES, new Object[] {
                    p.length > 1 ? Protocol.unesc(p[1]) : "",
                    new Integer(p.length > 2 && "1".equals(p[2]) ? 1 : 0) });
        } else if ("SEARCH_RES".equals(cmd)) {
            postEvent(EVT_SEARCH, new Object[] {
                    p.length > 1 ? Protocol.unesc(p[1]) : "",
                    new Integer(p.length > 2 ? parseInt(p[2]) : 0),
                    new Integer(p.length > 3 ? parseInt(p[3]) : 0) });
        } else if ("MSG".equals(cmd)) {
            if (p.length >= 4) {
                postEvent(EVT_MSG, new Object[] {
                        Protocol.unesc(p[1]), Protocol.unesc(p[2]), Protocol.unesc(p[3]),
                        new Long(p.length >= 5 ? parseLong(p[4]) : 0L),
                        p.length >= 6 ? p[5] : null });
            }
        } else if ("RECALL".equals(cmd)) {
            if (p.length >= 3) {
                postEvent(EVT_RECALL, new String[] { Protocol.unesc(p[1]), p[2] });
            }
        } else if ("POKE".equals(cmd)) {
            if (p.length >= 3) {
                postEvent(EVT_POKE, new String[] { Protocol.unesc(p[1]), Protocol.unesc(p[2]) });
            }
        } else if ("FEED_BEGIN".equals(cmd)) {
            postEvent(EVT_FEED_BEGIN, null);
        } else if ("FEED".equals(cmd)) {
            if (p.length >= 5) {
                postEvent(EVT_FEED, new Object[] {
                        Protocol.unesc(p[1]), new Long(parseLong(p[2])),
                        Protocol.unesc(p[3]), new Long(parseLong(p[4])) });
            }
        } else if ("FEED_END".equals(cmd)) {
            postEvent(EVT_FEED_END, null);
        } else if ("PROF_RES".equals(cmd)) {
            if (p.length >= 7) {
                postEvent(EVT_PROF, new Object[] {
                        Protocol.unesc(p[1]), new Integer(parseInt(p[2])), new Integer(parseInt(p[3])),
                        new Long(parseLong(p[4])), new Integer(parseInt(p[5])), new Integer(parseInt(p[6])) });
            }
        } else if ("PRES".equals(cmd)) {
            if (p.length >= 3) {
                postEvent(EVT_PRES, new Object[] { Protocol.unesc(p[1]), new Integer(parseInt(p[2])) });
            }
        } else if ("SYS".equals(cmd)) {
            postEvent(EVT_SYS, p.length > 1 ? Protocol.unesc(p[1]) : "");
        } else if ("BYE".equals(cmd)) {
            postEvent(EVT_BYE, p.length > 1 ? Protocol.unesc(p[1]) : "连接已断开");
            bye = true;
        } else if ("QRBEGIN".equals(cmd)) {
            postEvent(EVT_QR_BEGIN, p.length > 2 ? p[2] : "?");
        } else if ("QRDATA".equals(cmd)) {
            postEvent(EVT_QR_DATA, p.length > 1 ? p[1] : "");
        } else if ("QREND".equals(cmd)) {
            postEvent(EVT_QR_END, null);
        } else if ("QRDONE".equals(cmd)) {
            long qq = p.length > 1 ? parseLong(p[1]) : 0L;
            String tk = p.length > 2 ? p[2] : "";
            postEvent(EVT_QR_DONE, new Object[] { new Long(qq), tk });
        } else if ("AUTH_FAIL".equals(cmd)) {
            postEvent(EVT_LOGIN_FAIL, p.length > 1 ? Protocol.unesc(p[1]) : "凭证已失效,请重新扫码");
        } else if ("QRWAIT".equals(cmd)) {
            postEvent(EVT_QR_WAIT, null);
        } else if ("QREMPTY".equals(cmd)) {
            postEvent(EVT_QR_ERR, p.length > 1 ? Protocol.unesc(p[1]) : "获取二维码失败");
        } else if ("QRBUSY".equals(cmd)) {
            postEvent(EVT_QR_BUSY, p.length > 1 ? Protocol.unesc(p[1]) : "实例已满,请稍后重试");
        } else if ("SENDFAIL".equals(cmd)) {
            // 网关明确告知某条消息没发出去(OneBot 未连接 / QQ 侧拒绝)
            postEvent(EVT_SEND_FAIL, new String[] {
                    p.length > 1 ? p[1] : "",
                    p.length > 2 ? Protocol.unesc(p[2]) : "发送失败" });
        }
        // PONG 忽略
        return bye;
    }

    /** 网络线程断开;只允许当前连接触发事件,避免旧连接干扰新会话 */
    public void netDead(NetThread t, String reason) {
        if (net == t) {
            postEvent(EVT_BYE, reason);
        }
    }

    /** 诊断用:已收到的事件序号串(界面线程可见) */
    public String debugTrace = "";
    /** 诊断用:最后一条收到的原始协议行 */
    public String lastLine = "";

    /** 直接弹一个系统提示(用于网络层诊断,不依赖当前界面类型) */
    public void uiAlert(final String msg) {
        try {
            display.callSerially(new Runnable() {
                public void run() {
                    midlet.getUI().alert(msg);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void postEvent(final int evt, final Object data) {
        display.callSerially(new Runnable() {
            public void run() {
                dispatch(evt, data);
            }
        });
    }

    /** 待确认的登录账号:若 LOGIN_OK 丢失但已收到好友列表,也能判定登录成功 */
    private String pendingUser = null;

    private void markLoggedInIfNeeded() {
        if (user == null && pendingUser != null) {
            user = pendingUser;
            status = Protocol.ST_ONLINE;
            postEvent(EVT_LOGIN_OK, user);
        }
    }

    /** UI 线程:先更新会话状态,再通知界面;异常记录到 lastError 供诊断页查看 */
    private void dispatch(int evt, Object data) {
        try {
            dispatch0(evt, data);
        } catch (Throwable t) {
            String m = t.getClass().getName();
            if (t.getMessage() != null) {
                m = m + ":" + t.getMessage();
            }
            lastError = "ui:" + m;
        }
    }

    private void dispatch0(int evt, Object data) {
        if (debugTrace.length() > 120) {
            debugTrace = "";
        }
        debugTrace = debugTrace + evt + ",";
        if (evt == EVT_FL || evt == EVT_MSG || evt == EVT_PRES) {
            markLoggedInIfNeeded();
        }
        if (evt == EVT_FL) {
            friends.removeAllElements();
            Vector fl = (Vector) data;
            for (Enumeration e = fl.elements(); e.hasMoreElements();) {
                friends.addElement(e.nextElement());
            }
        } else if (evt == EVT_FR) {
            String from = (String) data;
            if (!pendingRequests.contains(from)) {
                pendingRequests.addElement(from);
            }
        } else if (evt == EVT_PRES) {
            Object[] o = (Object[]) data;
            String n = (String) o[0];
            int st = ((Integer) o[1]).intValue();
            if (n.equals(user)) {
                status = st;
            } else {
                Friend f = getFriend(n);
                if (f != null) {
                    f.status = st;
                }
            }
        } else if (evt == EVT_LOGIN_OK) {
            if (data instanceof Object[]) {
                Object[] o = (Object[]) data;
                user = (String) o[0];
                qq = ((Long) o[1]).longValue();
            } else {
                user = (String) data;
                qq = 0;
            }
            pendingUser = null;
            status = Protocol.ST_ONLINE;
        } else if (evt == EVT_BYE) {
            String reason = data == null ? "" : String.valueOf(data);
            markAllPendingFailed();   // 发送中的气泡全部标失败,别让用户以为发出去了
            close();
            // 显式登出才清空会话;网络断线保留聊天记录,重连后历史还在
            if (reason.indexOf("退出") >= 0) {
                reset();
            } else {
                resetKeepChats();
            }
        } else if (evt == EVT_MSG) {
            Object[] m = (Object[]) data;
            String from = (String) m[0];
            String text = (String) m[2];
            long time = m[3] == null ? 0L : ((Long) m[3]).longValue();
            String id = (String) m[4];
            ChatScreen c = getChat(from);
            c.addMessageEx(from, text, true, time, id);
        } else if (evt == EVT_RECALL) {
            String[] o = (String[]) data;
            getChat(o[0]).markRecalled(o[1]);
        } else if (evt == EVT_POKE) {
            String[] o = (String[]) data;
            getChat(o[0]).addSystemLine(o[1] + " 戳了戳你");
        } else if (evt == EVT_SEND_FAIL) {
            String[] o = (String[]) data;
            for (Enumeration e = chats.elements(); e.hasMoreElements();) {
                ((ChatScreen) e.nextElement()).markSendFailed(o[0], o[1]);
            }
        }
        midlet.getUI().dispatchEvent(evt, data);
    }

    // ---------------- 小工具 ----------------

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    private static String[] splitSemi(String s) {
        Vector v = new Vector();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == ';') {
                v.addElement(s.substring(start, i));
                start = i + 1;
            }
        }
        v.addElement(s.substring(start));
        String[] r = new String[v.size()];
        for (int i = 0; i < r.length; i++) {
            r[i] = (String) v.elementAt(i);
        }
        return r;
    }
}
