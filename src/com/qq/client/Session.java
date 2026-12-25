package com.qq.client;

import java.util.Enumeration;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Display;

import com.qq.client.model.Conversation;
import com.qq.client.model.Friend;
import com.qq.client.model.Group;
import com.qq.client.model.GroupMember;
import com.qq.client.model.Message;
import com.qq.client.model.Presence;
import com.qq.client.net.Base64;
import com.qq.client.net.FileStreamPayload;
import com.qq.client.net.Json;
import com.qq.client.net.NotifyTone;
import com.qq.client.net.OneBotWs;
import com.qq.client.net.StreamPayload;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.EventParser;
import com.qq.client.onebot.HttpApi;
import com.qq.client.onebot.Segment;
import com.qq.client.store.Rms;
import com.qq.client.ui.screens.ChatScreen;
import com.qq.client.ui.screens.HomeScreen;

/**
 * 会话中枢:持有连接、联系人、会话窗口,把协议端的事件和响应调度到 UI 线程。
 *
 * 这一层是重写前后差别最大的地方:
 * 旧版是"解析私有行协议 -> FL/MSG 等分支 -> 改 Session 状态";
 * 新版是"OneBot 事件 -> EventParser 归一 -> 改 Session 状态"。
 * UI 看到的事件号基本没变,但背后的语义从"某条行命令"变成了"某个 OneBot 事件"。
 *
 * 线程模型:
 *   - WS 线程:读帧、解析事件
 *   - HTTP 线程(HttpApi):低频读取(登录信息/列表/资料/历史),
 *     大列表在回调里转成 model 对象(只在局部 Vector 里)
 *   - UI 线程:所有对 friends/groups/chats 的改动、所有界面回调
 * 线程之间只通过 postEvent(display.callSerially) 交接,不共享可变集合。
 */
public class Session implements OneBotWs.Listener {

    // ---------------- 事件 ----------------

    /** 登录成功(拿到 get_login_info),data: Object[]{Long selfId, String nick} */
    public static final int EVT_LOGIN_OK = 1;
    /** 连接/登录失败,data: String 原因 */
    public static final int EVT_LOGIN_FAIL = 2;
    /** 好友列表已更新,data: Vector(Friend) */
    public static final int EVT_FL = 3;
    /** 收到一条消息,data: Object[]{String key, Message} */
    public static final int EVT_MSG = 7;
    /** 系统提示,data: String */
    public static final int EVT_SYS = 9;
    /** 连接断开,data: String 原因 */
    public static final int EVT_BYE = 10;
    /** 消息被撤回,data: String[]{key, messageId} */
    public static final int EVT_RECALL = 13;
    /** 通知/戳一戳,data: String[]{key, text} */
    public static final int EVT_POKE = 14;
    /** 资料返回,data: Object[]{Long id, Boolean isGroup, Object data, String err} */
    public static final int EVT_PROF = 18;
    /** 某条消息发送失败,data: String[]{localId, 原因} */
    public static final int EVT_SEND_FAIL = 27;
    /** 群列表已更新,data: Vector(Group) */
    public static final int EVT_GL = 28;
    /** 某条消息发送成功,data: String[]{localId, messageId} */
    public static final int EVT_SEND_OK = 29;
    /** 正在连接,data: String 地址 */
    public static final int EVT_CONNECTING = 30;
    /** 连接已建立(握手完成),data: null */
    public static final int EVT_OPEN = 31;
    /** 自身在线状态变化,data: Integer(Presence.*) */
    public static final int EVT_STATUS = 32;
    /** 历史消息回填,data: Object[]{String key, Vector(Message), Integer ticket} */
    public static final int EVT_HISTORY = 34;
    /** 更早一页历史,data: Object[]{String key, Vector(Message), Boolean hasMore, Integer ticket} */
    public static final int EVT_HISTORY_OLDER = 36;
    /** 首批历史请求失败,data: Object[]{String key, Integer ticket}(下次打开可重试) */
    public static final int EVT_HISTORY_FAIL = 38;
    /** 检测到账号变化,data: null(清空旧账号缓存并回主界面) */
    public static final int EVT_ACCOUNT_RESET = 39;
    /** 收藏表情 URL 列表,data: Vector(String) */
    public static final int EVT_FAVORITES = 37;
    /** get_recent_contact 的近似结果,data: Vector(Conversation) */
    public static final int EVT_RECENT = 35;
    /** 群成员列表,data: Object[]{Long groupId, Vector(GroupMember), String err} */
    public static final int EVT_GROUP_MEMBERS = 40;
    /** 群成员详情,data: Object[]{Long groupId, Long userId, Object data, String err} */
    public static final int EVT_GROUP_MEMBER_INFO = 41;
    /** 群文件统计,data: Object[]{Long groupId, Object data, String err} */
    public static final int EVT_GROUP_FILES = 42;
    /** 名片赞计数,data: Object[]{Long userId, Object data, String err} */
    public static final int EVT_PROFILE_LIKE = 43;
    /** 语音 get_record 结果,data: Object[]{String key, Integer requestId, byte[] audio, String err, String url} */
    public static final int EVT_VOICE_AUDIO = 44;
    /** 后台查到新版本(UpdateCheck),data: null;只是让界面重画小红点 */
    public static final int EVT_UPDATE = 45;

    /** 内部:探测到的好友分组名表(Long -> String) */
    private static final int EVT_CAPABILITY_CATS = 90;

    /** 单张图片上限。base64 会膨胀 4/3,CLDC 的堆经不起更大的了。 */
    private static final int MAX_IMAGE_BYTES = 400 * 1024;
    /** 单条语音上限(与 VoiceRecorder 的录制上限一致)。 */
    private static final int MAX_VOICE_BYTES = 512 * 1024;

    private final QQMidlet midlet;
    private final Display display;

    private OneBotWs ws;
    private Api api;
    /** 低频读取走 HTTP;事件和发送仍走 WS */
    private HttpApi http;
    private volatile boolean connecting;
    /** 前台/后台:后台时即使停在 ChatScreen,也不把新消息当"已看" */
    private volatile boolean foreground = true;
    /** 第一次完整加载(登录+好友/群/分组/版本)已完成;之后的 onOpen 走轻量探活 */
    private volatile boolean fullLoaded;
    /** 本轮完整加载中好友/群列表是否已成功(只在 HttpApi 工作线程写) */
    private boolean friendsLoaded;
    private boolean groupsLoaded;
    /** 最近一次登录成功的 self_id;用于重连时判断账号是否切换 */
    private volatile long knownSelfId;
    /** 当前缓存绑定的上游地址;切换上游/账号时清空旧缓存 */
    private String boundUpstream = "";
    /** 账号/连接数据代次:旧 HTTP/WS 回调与异步发送结果不得写入新代次 */
    private volatile int dataEpoch;
    /** 已收到的聊天事件和账号数据跨自动重连保留，换号/主动断网才作废。 */
    private volatile int accountEpoch;
    /** 登录结果、断线和换号提交共用，避免旧登录回执跨连接提交。 */
    private final Object loginLock = new Object();

    private static final class LoginCommit {
        final long id;
        final String nick;
        final int epoch;
        final Object token;
        final boolean same;

        LoginCommit(long id, String nick, int epoch, Object token, boolean same) {
            this.id = id;
            this.nick = nick;
            this.epoch = epoch;
            this.token = token;
            this.same = same;
        }
    }
    /** 收到 get_login_info 并确认 self_id 后才允许发送/认为已登录 */
    private volatile boolean selfVerified;
    /** 首次登录 self_id 与 RMS 缓存一致时,经 UI 线程恢复缓存 */
    private boolean restoreCacheOnLogin;

    /** 缓存写线程:所有保存都排队,且只保存调用线程先生成的行快照 */
    private final Vector saveQueue = new Vector();
    private final Object saveLock = new Object();
    private Thread saveThread;
    private volatile int saveEpoch;
    /** 会话预览/未读的写盘在 500ms 窗口内合并,避免每条消息都全量重写 RMS */
    private static final long CHAT_SAVE_DELAY_MS = 500;
    private long lastChatSaveAt = 0;
    private volatile boolean chatSaveDirty;
    private volatile boolean chatSaveScheduled;

    /** 协议端返回的 self_id(我的 QQ 号) */
    public long qq = 0;
    /** 我的昵称 */
    public String user = null;
    /** 我的在线状态(Presence.*) */
    public int status = Presence.OFFLINE;
    /** 离线演示模式:不连网络,内置演示数据 */
    public boolean demoMode = false;
    /** 协议端版本(get_version_info) */
    public String versionInfo = "";

    /** 好友(Vector<Friend>,只有私聊联系人) */
    public final Vector friends = new Vector();
    /** 群(Vector<Group>) */
    public final Vector groups = new Vector();

    /** key -> ChatScreen */
    private final Hashtable chats = new Hashtable();
    private final Vector chatOrder = new Vector();
    private static final int MAX_CHATS = 24;
    /** key -> Conversation 会话缓存(未读/预览/lastSeen) */
    private final Hashtable conversations = new Hashtable();
    /** 账号收藏表情的图片 URL(非标准 fetch_custom_face 扩展) */
    public final Vector favoriteFaces = new Vector();
    public volatile boolean favoritesLoaded;
    private volatile boolean favoritesLoading;

    /** 诊断:最后一次异常 */
    public String lastError = "";
    /** 诊断:最近事件号序列 */
    public String debugTrace = "";

    public Session(QQMidlet m) {
        midlet = m;
        display = m.getDisplay();
    }

    public QQMidlet getMidlet() {
        return midlet;
    }

    // ---------------- 连接 ----------------

    /**
     * 冷启动先判断 RMS 缓存是不是另一个上游留下的。没有元数据的旧版本数据
     * 保留一次(迁移),之后每次连接都会记录 upstream。
     */
    public void prepareCache(String url) {
        if (Rms.hasInvalidMarker()) {
            clearAccountData(); // 上次清库被中断,重来一遍
        }
        String u = url == null ? "" : url;
        String saved = Rms.loadUpstream();
        if (saved.length() > 0 && !saved.equals(u)) {
            clearAccountData();
        }
        boundUpstream = u;
        if (u.length() > 0) {
            Rms.saveUpstream(u);
        }
    }

    /**
     * 连到协议端。地址形如 ws://host:port/path。
     * 解析失败立刻回 EVT_LOGIN_FAIL,不让界面停在"一直在连"。
     */
    public void connect(String url, String token) {
        disconnect();
        String u = url == null ? "" : url;
        if (boundUpstream.length() > 0 && !boundUpstream.equals(u)) {
            clearAccountData();
            knownSelfId = 0;
        } else if (boundUpstream.length() == 0) {
            String saved = Rms.loadUpstream();
            if (saved.length() > 0 && !saved.equals(u)) {
                clearAccountData();
                knownSelfId = 0;
            }
        }
        boundUpstream = u;
        if (u.length() > 0) {
            Rms.saveUpstream(u);
        }
        try {
            http = HttpApi.fromUpstream(url, token);
        } catch (Throwable t) {
            postEvent(EVT_LOGIN_FAIL, OneBotWs.describe(t));
            return;
        }
        try {
            final OneBotWs[] holder = new OneBotWs[1];
            OneBotWs.Listener guard = new OneBotWs.Listener() {
                public void onOpen() {
                    if (holder[0] == ws) {
                        Session.this.onOpen();
                    }
                }
                public void onMessage(Json.Reader r) {
                    if (holder[0] == ws) {
                        Session.this.onMessage(r);
                    }
                }
                public void onClose(String reason) {
                    if (holder[0] == ws) {
                        Session.this.onClose(reason);
                    }
                }
            };
            ws = OneBotWs.fromUrl(url, token, guard);
            holder[0] = ws;
        } catch (Throwable t) {
            if (http != null) {
                http.stop();
                http = null;
            }
            postEvent(EVT_LOGIN_FAIL, OneBotWs.describe(t));
            return;
        }
        api = new Api(ws);
        connecting = true;
        status = Presence.OFFLINE;
        selfVerified = false;
        lastError = "";
        postEvent(EVT_CONNECTING, url);
        ws.start();
    }

    public void disconnect() {
        synchronized (loginLock) {
            dataEpoch++;
            accountEpoch++;
            selfVerified = false;
        }
        connecting = false;
        favoritesLoading = false;
        for (Enumeration e = chats.elements(); e.hasMoreElements();) {
            ((ChatScreen) e.nextElement()).onConnectionLost();
        }
        markAllPendingFailed();
        if (ws != null) {
            ws.stop();
            ws = null;
        }
        if (api != null) {
            api.stop();
            api = null;
        }
        if (http != null) {
            http.stop();
            http = null;
        }
        status = Presence.OFFLINE;
    }

    /** 握手完成且可发送 */
    public boolean connected() {
        OneBotWs w = ws;
        return w != null && w.ready() && selfVerified;
    }

    /** 批次操作绑定账户/连接代次,换号或重连后旧批次不能续用新连接 */
    public int connectionEpoch() {
        return dataEpoch;
    }

    public boolean isAccountVerified() {
        return selfVerified;
    }

    public boolean isConnecting() {
        return connecting;
    }

    public void setForeground(boolean f) {
        foreground = f;
    }

    /** 诊断:重连次数 */
    public int reconnectCount() {
        OneBotWs w = ws;
        return w == null ? 0 : w.reconnectCount;
    }

    // ---------------- OneBotWs.Listener(WS 线程) ----------------

    public void onOpen() {
        connecting = false;
        postEvent(EVT_OPEN, null);
        if (fullLoaded) {
            // 重连:只探一次账号,账号没变就不重拉列表/分组/版本
            reconnectProbe();
        } else {
            // 首次连接:完整加载
            fullLogin();
        }
    }

    /** 首次连接:登录信息 + 状态 + 版本 + 好友/群/分组 */
    private void fullLogin() {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        friendsLoaded = false;
        groupsLoaded = false;
        fullLoaded = false;
        final int epoch = dataEpoch;
        final Object connToken = ws == null ? null : ws.connectionToken();
        a.getLoginInfo(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                handleLogin(data, ok, message, true, epoch, connToken);
            }
        });
    }

    /** 重连:先拿 self_id;和上次一致就只恢复在线状态 */
    private void reconnectProbe() {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = dataEpoch;
        final Object connToken = ws == null ? null : ws.connectionToken();
        a.getLoginInfo(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                handleLogin(data, ok, message, false, epoch, connToken);
            }
        });
    }

    private static boolean sameConnection(OneBotWs w, Object token) {
        return w != null && token != null && w.connectionToken() == token;
    }

    private void handleLogin(Object data, boolean ok, String message, boolean first, int epoch,
            Object connToken) {
        synchronized (loginLock) {
            if (epoch != dataEpoch || !sameConnection(ws, connToken)) {
                return;
            }
            handleLoginLocked(data, ok, message, first, epoch, connToken);
        }
    }

    private void handleLoginLocked(Object data, boolean ok, String message, boolean first, int epoch,
            Object connToken) {
        if (epoch != dataEpoch || !sameConnection(ws, connToken)) {
            return;
        }
        if (!ok) {
            postEventAt(EVT_LOGIN_FAIL, "get_login_info 失败: " + message, epoch);
            return;
        }
        Hashtable d = Json.map(data);
        long id = Json.lng(d, "user_id");
        String nick = Json.str(d, "nickname");
        if (id == 0) {
            postEvent(EVT_LOGIN_FAIL, "协议端返回的 user_id 为 0");
            return;
        }
        boolean same = !first && fullLoaded && id == knownSelfId;
        long cachedSelf = 0;
        if (first) {
            Object[] self = Rms.loadSelf();
            if (self != null) {
                cachedSelf = ((Long) self[0]).longValue();
            }
        }
        int resultEpoch = epoch;
        boolean changed = (knownSelfId != 0 && id != knownSelfId)
                || (first && cachedSelf != 0 && id != cachedSelf)
                || (first && cachedSelf == 0 && Rms.hasAccountData());
        if (changed) {
            // 同一 Session 换了协议端账号:旧聊天/会话缓存不能混进新账号。
            dataEpoch++; // 丢弃旧连接已经排队的回调/UI 事件
            accountEpoch++;
            resultEpoch = dataEpoch;
            selfVerified = false;
            restoreCacheOnLogin = false;
            postEventAt(EVT_ACCOUNT_RESET, null, resultEpoch);
        } else if (first && cachedSelf != 0 && cachedSelf == id) {
            restoreCacheOnLogin = true; // 账号确认后才恢复 RMS 缓存
        }
        postEventAt(EVT_LOGIN_OK, new LoginCommit(id, nick, resultEpoch, connToken, same),
                resultEpoch);
    }

    public void onMessage(Json.Reader r) {
        final int account = accountEpoch;
        final int connection = dataEpoch;
        Api a = api;
        if (a == null) {
            return;
        }
        try {
            Api.Envelope env = a.readEnvelope(r);
            if (env.isEvent()) {
                handleEvent(env.fields, account, connection);
            } else {
                a.finish(env);
            }
        } catch (Throwable t) {
            lastError = OneBotWs.describe(t);
        }
    }

    public void onClose(String reason) {
        synchronized (loginLock) {
            connecting = false;
            selfVerified = false;
            dataEpoch++;
        }
        Api a = api;
        if (a != null) {
            a.reset("连接已断开");
        }
        postEvent(EVT_BYE, reason);
    }

    /** 事件归一后分发(WS 线程,只做整理,不碰共享状态) */
    private void handleEvent(Hashtable ev, int account, int connection) {
        if (!selfVerified || account != accountEpoch || connection != dataEpoch) {
            return; // 账号尚未确认:不把任何事件写进当前会话/未读
        }
        EventParser.Parsed p = EventParser.parse(ev, qq);
        if (p.kind == EventParser.KIND_MESSAGE && p.message != null) {
            postAccountEvent(EVT_MSG, new Object[] { p.key, p.message }, account);
            return;
        }
        if (p.kind == EventParser.KIND_NOTICE) {
            if (p.recallId != null && p.key != null) {
                postAccountEvent(EVT_RECALL, new String[] { p.key, p.recallId }, account);
            } else if (p.noticeText != null && p.key != null) {
                postAccountEvent(EVT_POKE, new String[] { p.key, p.noticeText }, account);
            }
            return;
        }
        if (p.kind == EventParser.KIND_META && p.heartbeatMs > 0) {
            int st = Presence.fromStatus(p.metaOnline, p.metaGood);
            postEventAt(EVT_STATUS, new Integer(st), connection);
        }
    }

    // ---------------- 拉取数据 ----------------

    public void requestFriends() {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = dataEpoch;
        final Vector acc = new Vector();
        a.getFriendList(new Api.Sink() {
            public void consume(Json.Reader r) throws java.io.IOException {
                if (r.skipWs() != '[') {
                    r.parseValue();
                    return;
                }
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) throws java.io.IOException {
                        Hashtable h = Json.map(v);
                        if (h == null) {
                            return;
                        }
                        long id = Json.lng(h, "user_id");
                        if (id == 0) {
                            return;
                        }
                        String nick = Json.str(h, "nickname");
                        String remark = Json.str(h, "remark");
                        Friend f = new Friend(id, Friend.KIND_PRIVATE,
                                remark.length() > 0 ? remark : nick);
                        f.remark = remark;
                        acc.addElement(f);
                    }
                });
            }

            public void done(boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                if (!ok) {
                    postEvent(EVT_SYS, "拉取好友列表失败: " + message);
                    return;
                }
                friendsLoaded = true;
                markFullLoaded();
                postEvent(EVT_FL, acc);
                probeCategory();
            }
        });
    }

    public void requestGroups() {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = dataEpoch;
        final Vector acc = new Vector();
        a.getGroupList(new Api.Sink() {
            public void consume(Json.Reader r) throws java.io.IOException {
                if (r.skipWs() != '[') {
                    r.parseValue();
                    return;
                }
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) throws java.io.IOException {
                        Hashtable h = Json.map(v);
                        if (h == null) {
                            return;
                        }
                        long id = Json.lng(h, "group_id");
                        if (id == 0) {
                            return;
                        }
                        acc.addElement(new Group(id, Json.str(h, "group_name"),
                                Json.integer(h, "member_count", 0)));
                    }
                });
            }

            public void done(boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                if (!ok) {
                    postEvent(EVT_SYS, "拉取群列表失败: " + message);
                    return;
                }
                groupsLoaded = true;
                markFullLoaded();
                postEvent(EVT_GL, acc);
            }
        });
    }

    /** 好友和群都成功拉过,才算完成一次完整加载 */
    private void markFullLoaded() {
        if (friendsLoaded && groupsLoaded) {
            fullLoaded = true;
        }
    }

    /**
     * get_friends_with_category 不在 OneBot 11 标准里,但它是 README 声明的前提。
     * 拿不到就只是没有分组名 —— 不做兜底、不降级提示。
     */
    private void probeCategory() {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = dataEpoch;
        final Hashtable catOf = new Hashtable();
        a.getFriendsWithCategory(new Api.Sink() {
            public void consume(Json.Reader r) throws java.io.IOException {
                if (r.skipWs() != '[') {
                    r.parseValue();
                    return;
                }
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) throws java.io.IOException {
                        Hashtable cat = Json.map(v);
                        if (cat == null) {
                            return;
                        }
                        String name = Json.str(cat, "categoryName");
                        Vector list = Json.vec(cat, "friendList");
                        if (list == null) {
                            return;
                        }
                        for (int i = 0; i < list.size(); i++) {
                            Hashtable fr = Json.map(list.elementAt(i));
                            long uid = Json.lng(fr, "user_id");
                            if (uid != 0 && name.length() > 0) {
                                catOf.put(new Long(uid), name);
                            }
                        }
                    }
                });
            }

            public void done(boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                if (!ok) {
                    // 分组接口是 README 里声明的前提,不做兜底:
                    // 拿不到就只是没有分组名,不专门提示、不切模式。
                    return;
                }
                postEvent(EVT_CAPABILITY_CATS, catOf);
            }
        });
    }

    private void requestStatus() {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = dataEpoch;
        a.getStatus(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch || !ok) {
                    return;
                }
                Hashtable d = Json.map(data);
                boolean online = Boolean.TRUE.equals(Json.get(d, "online"));
                boolean good = Boolean.TRUE.equals(Json.get(d, "good"));
                postEvent(EVT_STATUS, new Integer(Presence.fromStatus(online, good)));
            }
        });
    }

    private void requestVersion() {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = dataEpoch;
        a.getVersionInfo(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch || !ok) {
                    return;
                }
                Hashtable d = Json.map(data);
                final String text = (Json.str(d, "app_name") + " "
                        + Json.str(d, "app_version")).trim();
                try {
                    display.callSerially(new Runnable() {
                        public void run() {
                            if (epoch == dataEpoch) {
                                versionInfo = text;
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        });
    }

    // ---------------- 查询 ----------------

    public boolean isGroup(String key) {
        return Friend.kindOf(key) == Friend.KIND_GROUP;
    }

    /** 按会话键取私聊好友;群返回 null(群用 getGroup) */
    public Friend getFriend(String key) {
        if (key == null) {
            return null;
        }
        for (int i = 0; i < friends.size(); i++) {
            Friend f = (Friend) friends.elementAt(i);
            if (key.equals(f.key())) {
                return f;
            }
        }
        return null;
    }

    public Group getGroup(long groupId) {
        for (int i = 0; i < groups.size(); i++) {
            Group g = (Group) groups.elementAt(i);
            if (g.groupId == groupId) {
                return g;
            }
        }
        return null;
    }

    /** 会话显示名:好友名 / 群名 / 占位 */
    public String displayName(String key) {
        Friend f = getFriend(key);
        if (f != null) {
            return f.name;
        }
        if (isGroup(key)) {
            Group g = getGroup(Friend.idOf(key));
            if (g != null && g.groupName.length() > 0) {
                return g.groupName;
            }
        }
        return Friend.placeholderName(key);
    }

    /** 取得(或创建)与会话键对应的聊天窗口 */
    public ChatScreen getChat(String key) {
        ChatScreen c = (ChatScreen) chats.get(key);
        if (c == null) {
            c = new ChatScreen(key);
            c.init(midlet.getUI());
            chats.put(key, c);
            chatOrder.addElement(key);
            trimChats(key);
        } else if (chats.size() > 1) {
            chatOrder.removeElement(key);
            chatOrder.addElement(key);
        }
        return c;
    }

    /** 聊天页的正文/换行/图片都在内存:最多保留 24 个不活跃会话,其余靠历史接口重取。 */
    private void trimChats(String keep) {
        while (chats.size() > MAX_CHATS) {
            String victim = null;
            for (int i = 0; i < chatOrder.size(); i++) {
                String k = (String) chatOrder.elementAt(i);
                if (k.equals(keep)) {
                    continue;
                }
                ChatScreen cs = (ChatScreen) chats.get(k);
                if (cs == null) {
                    chatOrder.removeElementAt(i);
                    i--;
                    continue;
                }
                if (midlet.getUI().containsScreen(cs) || cs.hasPendingSend()) {
                    continue;
                }
                victim = k;
                break;
            }
            if (victim == null) {
                return;
            }
            chats.remove(victim);
            chatOrder.removeElement(victim);
        }
    }

    /** 会话键:内存里有 ChatScreen 的 + RMS 里缓存过的。 */
    public Vector conversationKeys() {
        Vector out = new Vector();
        for (Enumeration e = conversations.keys(); e.hasMoreElements();) {
            out.addElement(e.nextElement());
        }
        for (Enumeration e = chats.keys(); e.hasMoreElements();) {
            Object k = e.nextElement();
            if (conversations.get(k) == null) {
                out.addElement(k);
            }
        }
        return out;
    }

    /** 会话列表预览:有 ChatScreen 时以它为准(即使为空,也不回退旧缓存);否则用缓存 */
    public String getPreview(String key) {
        ChatScreen c = (ChatScreen) chats.get(key);
        if (c != null) {
            String p = c.getLastPreview();
            if (p.length() > 0 || c.hasMessages()) {
                return p; // 已有消息就以 ChatScreen 为准,即使为空也不回退旧缓存
            }
        }
        Conversation v = (Conversation) conversations.get(key);
        return v == null ? "" : v.preview;
    }

    public long getLastTime(String key) {
        ChatScreen c = (ChatScreen) chats.get(key);
        if (c != null) {
            long t = c.getLastTime();
            if (t > 0) {
                return t;
            }
        }
        Conversation v = (Conversation) conversations.get(key);
        return v == null ? 0 : v.time;
    }

    /** 冷启动近似:有新消息(不是准确未读数) */
    public boolean hasNew(String key) {
        Conversation v = (Conversation) conversations.get(key);
        return v != null && v.hasNew;
    }

    public Enumeration chatsElements() {
        return chats.elements();
    }

    public int getUnread(String key) {
        Conversation v = (Conversation) conversations.get(key);
        return v == null ? 0 : v.unread;
    }

    public boolean isPinned(String key) {
        Conversation v = (Conversation) conversations.get(key);
        return v != null && v.pinned;
    }

    public boolean isMuted(String key) {
        Conversation v = (Conversation) conversations.get(key);
        return v != null && v.muted;
    }

    /** 置顶切换;持久化随会话缓存一起保存。 */
    public void setPinned(String key, boolean pinned) {
        Conversation v = (Conversation) conversations.get(key);
        if (v == null || v.pinned == pinned) {
            return;
        }
        v.pinned = pinned;
        saveChatsLater();
    }

    /** 免打扰切换;未读保留但不再计入 tab 总数,取消免打扰后恢复显示。 */
    public void setMuted(String key, boolean muted) {
        Conversation v = (Conversation) conversations.get(key);
        if (v == null || v.muted == muted) {
            return;
        }
        v.muted = muted;
        saveChatsLater();
    }

    public void clearUnread(String key) {
        Conversation v = (Conversation) conversations.get(key);
        if (v == null) {
            // 没聊过的好友/群:清未读不应该凭空造出一条会话
            return;
        }
        v.unread = 0;
        v.hasNew = false;
        v.lastSeen = System.currentTimeMillis() / 1000L;
        saveChatsLater();
    }

    public int totalUnread() {
        int n = 0;
        for (Enumeration e = conversations.elements(); e.hasMoreElements();) {
            n += ((Conversation) e.nextElement()).unreadContribution();
        }
        return n;
    }

    private Conversation conversation(String key) {
        Conversation c = (Conversation) conversations.get(key);
        if (c == null) {
            c = new Conversation(key);
            conversations.put(key, c);
        }
        return c;
    }

    private boolean isViewingChat(String key) {
        ChatScreen c = (ChatScreen) chats.get(key);
        return c != null && foreground && midlet.getUI().getCurrent() == c;
    }

    /**
     * 唯一由 ChatScreen 同步预览/时间的入口。viewing=true 时才推进 lastSeen/清未读;
     * inbound=true 表示非自己的一条新消息且不在看,未读 +1(精确度只限本次运行)。
     */
    private void syncConversation(String key, boolean viewing, boolean inbound) {
        ChatScreen c = (ChatScreen) chats.get(key);
        if (c == null) {
            return;
        }
        Conversation v = conversation(key);
        v.setPreview(c.getLastPreview());
        long t = c.getLastTime();
        if (t > 0) {
            v.time = t;
        }
        if (viewing) {
            v.unread = 0;
            v.lastSeen = System.currentTimeMillis() / 1000L;
            v.hasNew = false;
        } else if (inbound) {
            v.unread++;
            v.hasNew = true;
        }
        saveChatsLater();
    }

    /** 本地动作(发送/已读)确知用户就在这个会话里;回填历史走 syncConversation。 */
    public void touchConversation(String key) {
        syncConversation(key, true, false);
    }

    // ---------------- 发送 ----------------

    public void sendMsg(String key, String text) {
        sendMsg(key, text, "");
    }

    /**
     * 发一条文本。localId 是本地气泡的标识,发送结果通过 EVT_SEND_OK /
     * EVT_SEND_FAIL 回来 —— 这样"发送中"能真的变成"已发送"或"失败",
     * 而不是靠超时猜。
     */
    public void sendMsg(final String key, String text, final String localId) {
        sendMsgSegments(key, Segment.textSegments(text), localId);
    }

    /** 发送任意消息段(文本/@/图片等),供输入框组装 at 段时使用。 */
    public void sendMsgSegments(final String key, Vector segs, final String localId) {
        Api a = api;
        if (a == null || !selfVerified) {
            postEvent(EVT_SEND_FAIL, new String[] { localId,
                    a == null ? "未连接" : "尚未确认账号" });
            return;
        }
        if (segs == null || segs.size() == 0) {
            postEvent(EVT_SEND_FAIL, new String[] { localId, "空消息" });
            return;
        }
        sendVia(a, key, segs, localId);
    }

    /**
     * 转发的无气泡发送:成功/失败只走 cb,不开本地乐观气泡。
     * cb 在 WS 回调线程触发,调用方自行切回 UI 线程。
     */
    public boolean sendRawSegments(final String key, Vector segs, final Api.Result cb) {
        Api a = api;
        if (a == null || !selfVerified) {
            if (cb != null) {
                cb.onResult(null, false, a == null ? "未连接" : "尚未确认账号");
            }
            return false;
        }
        if (segs == null || segs.size() == 0) {
            if (cb != null) {
                cb.onResult(null, false, "空消息");
            }
            return false;
        }
        final long id = Friend.idOf(key);
        if (id <= 0L) {
            if (cb != null) {
                cb.onResult(null, false, "无效会话");
            }
            return false;
        }
        final int epoch = dataEpoch;
        Api.Result guarded = new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (cb == null) {
                    return;
                }
                if (epoch != dataEpoch) {
                    cb.onResult(null, false, "连接已变更");
                    return;
                }
                cb.onResult(data, ok, message);
            }
        };
        Api.Sink sink = Api.collect(guarded);
        if (isGroup(key)) {
            a.sendGroup(id, segs, sink);
        } else {
            a.sendPrivate(id, segs, sink);
        }
        return true;
    }

    /** 已绑定点击时连接令牌的原始段发送；自动重连后旧分享卡片不能落到新连接。 */
    public boolean sendRawSegmentsBound(final String key, Vector segs, Object token,
            final int expectedEpoch, final Api.Result cb) {
        Api a = api;
        if (a == null || !selfVerified) {
            if (cb != null) {
                cb.onResult(null, false, a == null ? "未连接" : "尚未确认账号");
            }
            return false;
        }
        if (token == null || segs == null || segs.size() == 0) {
            if (cb != null) {
                cb.onResult(null, false, "连接已变更");
            }
            return false;
        }
        final long id = Friend.idOf(key);
        if (id <= 0L) {
            if (cb != null) {
                cb.onResult(null, false, "无效会话");
            }
            return false;
        }
        Api.Result guarded = new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (cb == null) {
                    return;
                }
                if (expectedEpoch != dataEpoch) {
                    cb.onResult(null, false, "连接已变更");
                    return;
                }
                cb.onResult(data, ok, message);
            }
        };
        Api.Sink sink = Api.collect(guarded);
        if (isGroup(key)) {
            a.sendGroupBound(id, segs, sink, token);
        } else {
            a.sendPrivateBound(id, segs, sink, token);
        }
        return true;
    }

    /** A1 兜底:rawSegments 缺失时按 message_id 走 get_msg。回调在 HTTP 线程。 */
    public void requestMessageById(final String messageId, final Api.Result cb) {
        HttpApi a = http;
        if (a == null) {
            if (cb != null) {
                cb.onResult(null, false, "HTTP 未连接");
            }
            return;
        }
        final int epoch = dataEpoch;
        a.getMsg(messageId, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (cb == null) {
                    return;
                }
                if (epoch != dataEpoch) {
                    cb.onResult(null, false, "连接已变更");
                    return;
                }
                cb.onResult(data, ok, message);
            }
        });
    }

    /** 发一张图片。超过上限直接回失败,不把堆撑爆。 */
    public boolean sendImage(String key, byte[] data, String name) {
        return sendImage(key, data, name, "");
    }

    public boolean sendImage(String key, byte[] data, String name, String localId) {
        if (data == null || data.length == 0) {
            return false;
        }
        if (data.length > MAX_IMAGE_BYTES) {
            return false;
        }
        Api a = api;
        if (a == null || !selfVerified) {
            postEvent(EVT_SEND_FAIL, new String[] { localId,
                    a == null ? "未连接" : "尚未确认账号" });
            return false;
        }
        String b64 = Base64.encode(data);
        sendVia(a, key, Segment.imageSegment("base64://" + b64), localId);
        return true;
    }

    /**
     * 发一条语音(OneBot record 段)。和图片一样用 base64://,
     * 协议端负责把录到的格式转成 QQ 要的 SILK。
     */
    public boolean sendRecord(String key, byte[] data) {
        return sendRecord(key, data, "");
    }

    public boolean sendRecord(String key, byte[] data, String localId) {
        if (data == null || data.length == 0) {
            return false;
        }
        if (data.length > MAX_VOICE_BYTES) {
            return false;
        }
        Api a = api;
        if (a == null || !selfVerified) {
            postEvent(EVT_SEND_FAIL, new String[] { localId,
                    a == null ? "未连接" : "尚未确认账号" });
            return false;
        }
        String b64 = Base64.encode(data);
        sendVia(a, key, Segment.recordSegment("base64://" + b64), localId);
        return true;
    }

    /** 发一条视频(OneBot video 段,base64://)。相机录像/相册视频走这里。 */
    public boolean sendVideo(String key, byte[] data, String localId) {
        if (data == null || data.length == 0) {
            return false;
        }
        Api a = api;
        if (a == null || !selfVerified) {
            postEvent(EVT_SEND_FAIL, new String[] { localId,
                    a == null ? "未连接" : "尚未确认账号" });
            return false;
        }
        String b64 = Base64.encode(data);
        sendVia(a, key, Segment.videoSegment("base64://" + b64), localId);
        return true;
    }

    /**
     * 从本地临时文件发视频:payload 交给 Api/OneBotWs 按块读并分片发送,
     * 不在客户端构造整段 Base64 字符串。发送完成/失败后由 Api 关闭源(并删除临时文件)。
     */
    public boolean sendVideoFile(String key, String fileUrl, String localId) {
        if (fileUrl == null || fileUrl.length() == 0) {
            return false;
        }
        Api a = api;
        if (a == null || !selfVerified) {
            postEvent(EVT_SEND_FAIL, new String[] { localId,
                    a == null ? "未连接" : "尚未确认账号" });
            return false;
        }
        FileStreamPayload payload;
        try {
            // 保留录像文件:本地 [视频] 气泡还要用它回放;清理策略由上层另行处理
            payload = new FileStreamPayload(fileUrl, false);
        } catch (Throwable t) {
            postEvent(EVT_SEND_FAIL, new String[] { localId, "打开视频失败" });
            return false;
        }
        sendVia(a, key, Segment.videoSegment(Api.streamRef()), localId, payload);
        return true;
    }

    private void sendVia(Api a, final String key, Vector segs, final String localId) {
        sendVia(a, key, segs, localId, null);
    }

    private void sendVia(Api a, final String key, Vector segs, final String localId,
            StreamPayload payload) {
        final int epoch = accountEpoch;
        long id = Friend.idOf(key);
        if (id <= 0L) {
            closePayload(payload);
            postEvent(EVT_SEND_FAIL, new String[] { localId, "无效会话" });
            return;
        }
        touchConversation(key);
        Api.Sink sink = Api.collect(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != accountEpoch) {
                    return;
                }
                if (!ok) {
                    postAccountEvent(EVT_SEND_FAIL, new String[] { localId, message }, epoch);
                    return;
                }
                Hashtable d = Json.map(data);
                String mid = "";
                if (d != null) {
                    long id = Json.lng(d, "message_id");
                    if (id != 0) {
                        mid = Long.toString(id);
                    }
                }
                postAccountEvent(EVT_SEND_OK, new String[] { localId, mid }, epoch);
            }
        });
        if (isGroup(key)) {
            if (payload != null) {
                a.sendGroupStream(id, segs, sink, payload);
            } else {
                a.sendGroup(id, segs, sink);
            }
        } else {
            if (payload != null) {
                a.sendPrivateStream(id, segs, sink, payload);
            } else {
                a.sendPrivate(id, segs, sink);
            }
        }
    }

    private static void closePayload(StreamPayload payload) {
        if (payload != null) {
            try {
                payload.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 撤回一条消息(messageId 为 OneBot 的 message_id 字符串) */
    public void sendRecall(String messageId) {
        sendRecall(null, messageId);
    }

    public void sendRecall(final String key, final String messageId) {
        Api a = api;
        if (a == null || !selfVerified || messageId == null) {
            return;
        }
        final int epoch = accountEpoch;
        long id;
        try {
            id = Long.parseLong(messageId);
        } catch (NumberFormatException e) {
            return;
        }
        a.deleteMsg(id, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != accountEpoch) {
                    return;
                }
                if (!ok) {
                    postAccountEvent(EVT_SYS, "撤回失败: " + message, epoch);
                } else if (key != null && key.length() > 0) {
                    // 服务端确认后才改气泡;本地不再先占位
                    postAccountEvent(EVT_RECALL, new String[] { key, messageId }, epoch);
                }
            }
        });
    }

    /** 尽力而为的扩展写动作:只发,不探测/不预检;失败文案原样显示。 */
    private void callExtensionWrite(final String action, Hashtable p,
                                    final String okText, final String failPrefix,
                                    final Api.Result cb) {
        Api a = api;
        if (a == null || !selfVerified) {
            String why = a == null ? "未连接" : "尚未确认账号";
            if (cb != null) {
                cb.onResult(null, false, why);
            } else {
                postEvent(EVT_SYS, failPrefix + why);
            }
            return;
        }
        final int epoch = dataEpoch;
        a.call(action, p, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch) {
                    if (cb != null) {
                        cb.onResult(null, false, "连接已变更");
                    }
                    return;
                }
                if (cb != null) {
                    cb.onResult(data, ok, message);
                } else {
                    postEvent(EVT_SYS, ok ? okText : (failPrefix + message));
                }
            }
        });
    }

    /** 收藏(NapCat 扩展):rawData/brief 原样发;不判断能力或权限。 */
    public void createCollection(String rawData, String brief) {
        createCollection(rawData, brief, null);
    }

    public void createCollection(String rawData, String brief, Api.Result cb) {
        Hashtable p = Api.params();
        p.put("rawData", rawData == null ? "" : rawData);
        p.put("brief", brief == null ? "" : brief);
        callExtensionWrite("create_collection", p, "已收藏", "收藏失败: ", cb);
    }

    /** 设为精华(NapCat 扩展):只发 set_essence_msg,不预判管理员。 */
    public void setEssenceMsg(String messageId) {
        setEssenceMsg(messageId, null);
    }

    public void setEssenceMsg(String messageId, Api.Result cb) {
        Hashtable p = Api.params();
        p.put("message_id", messageId == null ? "" : messageId);
        callExtensionWrite("set_essence_msg", p, "已设为精华", "设为精华失败: ", cb);
    }

    /** A2 读取合并转发:A2 的 HTTP action 包装,回调在 HTTP 线程。 */
    public void requestForwardMsg(final String forwardId, final Api.Result cb) {
        HttpApi a = http;
        if (a == null) {
            if (cb != null) {
                cb.onResult(null, false, "HTTP 未连接");
            }
            return;
        }
        final int epoch = dataEpoch;
        a.getForwardMsg(forwardId, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (cb == null) {
                    return;
                }
                if (epoch != dataEpoch) {
                    cb.onResult(null, false, "连接已变更");
                    return;
                }
                cb.onResult(data, ok, message);
            }
        });
    }

    /** 请求资料(好友或群) */
    public void requestProfile(String key) {
        HttpApi a = http;
        if (a == null) {
            return;
        }
        final long id = Friend.idOf(key);
        final Boolean group = isGroup(key) ? Boolean.TRUE : Boolean.FALSE;
        final int epoch = dataEpoch;
        Api.Result cb = new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                if (!ok) {
                    postEvent(EVT_PROF, new Object[] { new Long(id), group, null, message });
                    return;
                }
                postEvent(EVT_PROF, new Object[] { new Long(id), group, data, "" });
            }
        };
        if (group.booleanValue()) {
            a.getGroupInfo(id, cb);
        } else {
            a.getStrangerInfo(id, cb);
        }
    }

    /**
     * 请求群成员列表。响应可能很大,只流式取前 15 个用于资料页宫格;
     * 失败时发 err 非空的同形事件,由 UI 显示不可用,不造占位成员。
     */
    public void requestGroupMembers(final long groupId) {
        HttpApi a = http;
        if (a == null || groupId <= 0L) {
            return;
        }
        final int epoch = dataEpoch;
        final Vector acc = new Vector();
        a.getGroupMemberList(groupId, new Api.Sink() {
            public void consume(Json.Reader r) throws java.io.IOException {
                if (r.skipWs() != '[') {
                    r.parseValue();
                    return;
                }
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) throws java.io.IOException {
                        if (acc.size() >= 15) {
                            return;
                        }
                        GroupMember gm = GroupMember.fromMap(v);
                        if (gm != null) {
                            acc.addElement(gm);
                        }
                    }
                });
            }

            public void done(boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                if (!ok) {
                    postEvent(EVT_GROUP_MEMBERS, new Object[] { new Long(groupId),
                            null, message == null ? "" : message });
                    return;
                }
                postEvent(EVT_GROUP_MEMBERS, new Object[] { new Long(groupId), acc, "" });
            }
        });
    }

    /** 请求群成员详情(群名片/头衔/角色/群等级/入群时间)。 */
    public void requestGroupMemberInfo(final long groupId, final long userId) {
        HttpApi a = http;
        if (a == null || groupId <= 0L || userId <= 0L) {
            return;
        }
        final int epoch = dataEpoch;
        a.getGroupMemberInfo(groupId, userId, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                postEvent(EVT_GROUP_MEMBER_INFO, new Object[] { new Long(groupId),
                        new Long(userId), ok ? data : null,
                        ok ? "" : (message == null ? "" : message) });
            }
        });
    }

    /** 群文件统计(扩展动作);失败时不显示这一行,不拿 0 冒充成功。 */
    public void requestGroupFileInfo(final long groupId) {
        HttpApi a = http;
        if (a == null || groupId <= 0L) {
            return;
        }
        final int epoch = dataEpoch;
        a.getGroupFileSystemInfo(groupId, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                postEvent(EVT_GROUP_FILES, new Object[] { new Long(groupId),
                        ok ? data : null, ok ? "" : (message == null ? "" : message) });
            }
        });
    }

    /**
     * QZone 扩展 action 统一入口。回调可能在读线程或发送线程，界面负责切回 UI。
     * QZone 不是 OneBot 标准动作,但 SnowLuma 通过同一 WS action 通道暴露。
     */
    public String requestQzone(String action, Hashtable params, Api.Result cb) {
        Api a = api;
        if (a == null || !selfVerified) {
            if (cb != null) {
                cb.onResult(null, false, a == null ? "未连接" : "尚未确认账号");
            }
            return "";
        }
        return a.call(action, params, cb);
    }

    /** 当前物理连接的发送令牌；没有连接时为 null。 */
    public Object qzoneConnectionToken() {
        Api a = api;
        return a == null ? null : a.connectionToken();
    }

    /** 点击时绑定连接令牌，编码与写帧在 Api 的发送线程完成。 */
    public String requestQzoneBound(String action, Hashtable params, Object token, int expectedEpoch,
            Api.Result cb) {
        return requestQzoneBound(action, params, token, expectedEpoch, null, cb);
    }

    public String requestQzoneBound(String action, Hashtable params, Object token, int expectedEpoch,
            byte[][] images, Api.Result cb) {
        Api a = api;
        if (a == null || !selfVerified) {
            if (cb != null) {
                cb.onResult(null, false, a == null ? "未连接" : "尚未确认账号");
            }
            return "";
        }
        if (expectedEpoch != dataEpoch || token == null) {
            if (cb != null) {
                cb.onResult(null, false, "连接已变更，请重试");
            }
            return "";
        }
        if (images != null && images.length > 0) {
            return a.callWithImages(action, params, images, cb, token);
        }
        return a.callBound(action, params, cb, token);
    }

    /** 只在发起请求时的连接代次仍然有效时入队；换号/重连后旧草稿不能落到新连接。 */
    public String requestQzoneAtEpoch(String action, Hashtable params, int expectedEpoch,
            Api.Result cb) {
        Api a = api;
        if (a == null || !selfVerified) {
            if (cb != null) {
                cb.onResult(null, false, a == null ? "未连接" : "尚未确认账号");
            }
            return "";
        }
        if (expectedEpoch != dataEpoch) {
            if (cb != null) {
                cb.onResult(null, false, "连接已变更，请重试");
            }
            return "";
        }
        return a.call(action, params, cb);
    }

    /** 名片赞计数(扩展动作);失败时资料页只是没有这一行,不装成 0。 */
    public void requestProfileLike(final long userId) {
        HttpApi a = http;
        if (a == null || userId <= 0L) {
            return;
        }
        final int epoch = dataEpoch;
        a.getProfileLike(userId, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                postEvent(EVT_PROFILE_LIKE, new Object[] { new Long(userId),
                        ok ? data : null, ok ? "" : (message == null ? "" : message) });
            }
        });
    }


    /**
     * 请求协议端把语音转成 MMAPI 可播放的格式(SnowLuma/NapCat 的 get_record)。
     * 兼容性动作:标准 OneBot 不支持时返回 err,由 ChatScreen 退回直链或明确提示。
     */
    public void requestVoiceAudio(final String key, final String file,
            final int requestId, final String outFormat) {
        final HttpApi a = http;
        if (a == null || file == null || file.length() == 0) {
            postEvent(EVT_VOICE_AUDIO, new Object[] { key, new Integer(requestId),
                    null, "当前没有可用连接", "" });
            return;
        }
        final int epoch = dataEpoch;
        a.getRecord(file, outFormat, new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != dataEpoch) {
                    return;
                }
                byte[] audio = null;
                String err = "";
                String url = "";
                if (ok && data != null) {
                    // get_record 的 url 是原始语音直链,只在最终失败时作为回退提示;
                    // 成功路径优先用 out_format 转出的 base64。
                    String rawUrl = Json.str(data, "url");
                    if (rawUrl.length() > 0) {
                        url = rawUrl;
                    }
                    String b64 = Json.str(data, "base64");
                    if (b64.length() > 0) {
                        try {
                            audio = Base64.decode(b64);
                            if (audio.length == 0) {
                                audio = null;
                                err = "协议端返回了空语音";
                            } else if (audio.length > MAX_VOICE_BYTES) {
                                audio = null;
                                err = "转码后的语音超过 512KB";
                            }
                        } catch (Throwable t) {
                            audio = null;
                            err = "语音 base64 解码失败";
                        }
                    } else {
                        err = "协议端没有返回可播放的语音";
                    }
                } else {
                    err = message == null ? "" : message;
                }
                postEvent(EVT_VOICE_AUDIO, new Object[] { key, new Integer(requestId),
                        audio, err, url });
            }
        });
    }

    /**
     * 往回翻历史消息。
     *
     * OneBot 不补断线期间的消息,也不保存本地历史,所以"离线缓冲"这条路不存在;
     * get_*_msg_history 是唯一能把上下文补回来的接口(而且是非标准接口,
     * 协议端不支持时静默失败,聊天页只显示新消息 —— 不装作有历史)。
     */
    private int requestSeq;

    private synchronized int nextRequestTicket() {
        requestSeq++;
        if (requestSeq <= 0) {
            requestSeq = 1;
        }
        return requestSeq;
    }

    public int requestHistory(final String key, int count) {
        final int ticket = nextRequestTicket();
        final int epoch = accountEpoch;
        long id = Friend.idOf(key);
        HttpApi a = http;
        if (a == null || id <= 0L) {
            postEvent(EVT_HISTORY_FAIL, new Object[] { key, new Integer(ticket) });
            return ticket;
        }
        Api.Result cb = new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != accountEpoch) {
                    return;
                }
                if (!ok) {
                    postAccountEvent(EVT_HISTORY_FAIL, new Object[] { key, new Integer(ticket) },
                            epoch);
                    return;
                }
                Vector list = Json.vec(Json.map(data), "messages");
                if (list == null) {
                    postAccountEvent(EVT_HISTORY_FAIL, new Object[] { key, new Integer(ticket) },
                            epoch);
                    return;
                }
                postAccountEvent(EVT_HISTORY, new Object[] { key,
                        parseHistoryMessages(list), new Integer(ticket) }, epoch);
            }
        };
        if (isGroup(key)) {
            a.getGroupMsgHistory(id, count, Api.collect(cb));
        } else {
            a.getFriendMsgHistory(id, count, Api.collect(cb));
        }
        return ticket;
    }

    /**
     * 往上翻一页。协议端的游标参数是 message_id(不是 message_seq):
     * 传当前最旧一条的 id,返回包含它自己的一页更早消息,由 ChatScreen 去重。
     */
    public int requestHistoryBefore(final String key, final int count, String beforeId) {
        return requestHistoryBefore(key, count, beforeId, 0L);
    }

    public int requestHistoryBefore(final String key, final int count,
                                     String beforeId, long beforeSeq) {
        final int ticket = nextRequestTicket();
        final int epoch = accountEpoch;
        final HttpApi a = http;
        if (a == null) {
            postEvent(EVT_HISTORY_OLDER, new Object[] {
                    key, new Vector(), Boolean.TRUE, new Integer(ticket) });
            return ticket;
        }
        Api.Result cb = new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                if (epoch != accountEpoch) {
                    return;
                }
                Vector acc = new Vector();
                boolean more = true;
                if (ok) {
                    Vector list = Json.vec(Json.map(data), "messages");
                    if (list == null) {
                        more = false;
                    } else {
                        acc = parseHistoryMessages(list);
                        more = list.size() >= count;
                    }
                }
                postAccountEvent(EVT_HISTORY_OLDER, new Object[] {
                        key, acc, more ? Boolean.TRUE : Boolean.FALSE,
                        new Integer(ticket) }, epoch);
            }
        };
        long seq = beforeSeq;
        if (seq <= 0 && beforeId != null && beforeId.length() > 0) {
            // seq 缺失时按 message_id 强转兜底;协议端只认哪一个都能有值
            try {
                seq = Long.parseLong(beforeId);
            } catch (NumberFormatException ignored) {
            }
        }
        long id = Friend.idOf(key);
        if (isGroup(key)) {
            a.getGroupMsgHistory(id, count, beforeId, seq, Api.collect(cb));
        } else {
            a.getFriendMsgHistory(id, count, beforeId, seq, Api.collect(cb));
        }
        return ticket;
    }

    private Vector parseHistoryMessages(Vector list) {
        Vector acc = new Vector();
        for (int i = 0; i < list.size(); i++) {
            Hashtable ev = Json.map(list.elementAt(i));
            if (ev == null) {
                continue;
            }
            EventParser.Parsed p = EventParser.parse(ev, qq);
            if (p.kind == EventParser.KIND_MESSAGE && p.message != null) {
                acc.addElement(p.message);
            }
        }
        return acc;
    }

    /** 重新拉一遍联系人 */
    public void refreshAll() {
        requestFriends();
        requestGroups();
        requestFavoriteFaces();
    }

    // ---------------- 复位 ----------------

    public void reset() {
        disconnect();
        clearAccountData();
        knownSelfId = 0;
        boundUpstream = "";
        fullLoaded = false;
        friendsLoaded = false;
        groupsLoaded = false;
    }

    /** 账号确认后把匹配的缓存联系人/会话摆上界面,别让用户对着空列表等网络 */
    public void loadCached() {
        try {
            if (Rms.hasInvalidMarker()) {
                Rms.clearAccountData();
                return;
            }
            Vector f = Rms.loadFriends();
            for (int i = 0; i < f.size(); i++) {
                friends.addElement(f.elementAt(i));
            }
            Vector g = Rms.loadGroups();
            for (int i = 0; i < g.size(); i++) {
                groups.addElement(g.elementAt(i));
            }
            Object[] self = Rms.loadSelf();
            if (self != null) {
                qq = ((Long) self[0]).longValue();
                user = (String) self[1];
            }
            Vector cs = Rms.loadChats();
            for (int i = 0; i < cs.size(); i++) {
                Conversation c = (Conversation) cs.elementAt(i);
                // 上次运行的未读数字在冷启动后不可信:降级为"有新消息"红点,不冒充数字。
                if (c.unread > 0) {
                    c.unread = 0;
                    c.hasNew = true;
                }
                conversations.put(c.key, c);
            }
            Vector faces = Rms.loadFaces();
            for (int i = 0; i < faces.size(); i++) {
                favoriteFaces.addElement(faces.elementAt(i));
            }
            if (favoriteFaces.size() > 0) {
                favoritesLoaded = true;
            }
        } catch (Throwable t) {
            lastError = "读取缓存失败: " + OneBotWs.describe(t);
        }
    }

    /** 把所有会话里"发送中"的气泡标为失败 */
    public void markAllPendingFailed() {
        for (Enumeration e = chats.elements(); e.hasMoreElements();) {
            ((ChatScreen) e.nextElement()).markAllPendingFailed();
        }
    }

    // ---------------- 线程交接 ----------------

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

    void postEvent(final int evt, final Object data) {
        postEventAt(evt, data, dataEpoch);
    }

    /** 聊天事件、已结算的回执及历史等账号数据按接收或请求时的账号投递。 */
    private void postAccountEvent(int evt, Object data, int expectedEpoch) {
        queueEvent(evt, data, expectedEpoch, true);
    }

    /** 用发起请求时的代次投递；不能使用调用时的当前代次。 */
    void postEventAt(int evt, Object data, int expectedEpoch) {
        queueEvent(evt, data, expectedEpoch, false);
    }

    private void queueEvent(final int evt, final Object data, final int expectedEpoch,
            final boolean accountScoped) {
        try {
            display.callSerially(new Runnable() {
                public void run() {
                    if (expectedEpoch != (accountScoped ? accountEpoch : dataEpoch)) {
                        return;
                    }
                    try {
                        dispatch(evt, data);
                    } catch (Throwable t) {
                        lastError = "ui: " + OneBotWs.describe(t);
                    }
                }
            });
        } catch (Throwable t) {
            // 界面还没准备好(或已销毁),丢掉这条事件
        }
    }

    /** UI 线程:先改会话状态,再通知界面 */
    private void dispatch(int evt, Object data) {
        if (debugTrace.length() > 120) {
            debugTrace = "";
        }
        debugTrace = debugTrace + evt + ",";

        if (evt == EVT_SYS) {
            String msg = data == null ? "" : String.valueOf(data);
            if (msg.length() > 0) {
                midlet.getUI().alert(msg);
            }
            return;
        }

        if (evt == EVT_LOGIN_OK) {
            LoginCommit c = (LoginCommit) data;
            synchronized (loginLock) {
                if (c.epoch != dataEpoch || !sameConnection(ws, c.token)) {
                    return;
                }
                if (restoreCacheOnLogin) {
                    restoreCacheOnLogin = false;
                    loadCached(); // 账号已确认与缓存一致,现在才恢复旧会话/联系人
                }
                knownSelfId = c.id;
                qq = c.id;
                user = c.nick;
                status = Presence.ONLINE;
                selfVerified = true;
                if (!c.same) {
                    fullLoaded = false;
                    friendsLoaded = false;
                    groupsLoaded = false;
                }
            }
            if (!c.same) {
                requestStatus();
                requestVersion();
                requestFriends();
                requestGroups();
                probeRecentContacts();
                requestFavoriteFaces();
            }
            saveSelfLater();
        } else if (evt == EVT_FL) {
            friends.removeAllElements();
            Vector v = (Vector) data;
            for (int i = 0; i < v.size(); i++) {
                friends.addElement(v.elementAt(i));
            }
            saveFriendsLater();
        } else if (evt == EVT_GL) {
            groups.removeAllElements();
            Vector v = (Vector) data;
            for (int i = 0; i < v.size(); i++) {
                groups.addElement(v.elementAt(i));
            }
            saveGroupsLater();
        } else if (evt == EVT_CAPABILITY_CATS) {
            applyCategories((Hashtable) data);
        } else if (evt == EVT_STATUS) {
            status = ((Integer) data).intValue();
        } else if (evt == EVT_MSG) {
            Object[] o = (Object[]) data;
            String key = (String) o[0];
            Message m = (Message) o[1];
            if (key == null) {
                return;
            }
            ChatScreen c = getChat(key);
            boolean added = c.addMessage(m);
            if (added) {
                syncConversation(key, isViewingChat(key), !m.me);
                if (!m.me && Settings.notifySound) {
                    try {
                        NotifyTone.play(Settings.notifyVolume);
                    } catch (Throwable ignored) {
                        // 没有 JSR-135 tone 时静默;不影响消息上屏
                    }
                }
            }
        } else if (evt == EVT_VOICE_AUDIO) {
            Object[] o = (Object[]) data;
            ChatScreen c = (ChatScreen) chats.get((String) o[0]);
            if (c != null) {
                c.onVoiceAudio(((Integer) o[1]).intValue(), (byte[]) o[2],
                        (String) o[3], (String) o[4]);
            }
            return;
        } else if (evt == EVT_RECENT) {
            mergeRecent((Vector) data);
        } else if (evt == EVT_FAVORITES) {
            favoriteFaces.removeAllElements();
            Vector v = (Vector) data;
            for (int i = 0; i < v.size(); i++) {
                favoriteFaces.addElement(v.elementAt(i));
            }
            favoritesLoaded = true;
            saveFavoritesLater();
        } else if (evt == EVT_RECALL) {
            String[] o = (String[]) data;
            if (o[0] != null) {
                getChat(o[0]).markRecalled(o[1]);
                syncConversation(o[0], isViewingChat(o[0]), false);
            }
        } else if (evt == EVT_POKE) {
            String[] o = (String[]) data;
            getChat(o[0]).addSystemLine(o[1]);
        } else if (evt == EVT_HISTORY) {
            Object[] o = (Object[]) data;
            String key = (String) o[0];
            ChatScreen c = (ChatScreen) chats.get(key);
            if (c != null && o.length >= 3) {
                c.prependHistory((Vector) o[1], ((Integer) o[2]).intValue());
                // 回填不是用户新查看:离开页面后才到的回调不能推进 lastSeen。
                syncConversation(key, isViewingChat(key), false);
            }
        } else if (evt == EVT_HISTORY_FAIL) {
            Object[] o = (Object[]) data;
            ChatScreen c = (ChatScreen) chats.get((String) o[0]);
            if (c != null && o.length >= 2) {
                c.historyFailed(((Integer) o[1]).intValue());
            }
        } else if (evt == EVT_HISTORY_OLDER) {
            Object[] o = (Object[]) data;
            ChatScreen c = (ChatScreen) chats.get((String) o[0]);
            if (c != null && o.length >= 4) {
                c.prependOlder((Vector) o[1],
                        ((Boolean) o[2]).booleanValue(),
                        ((Integer) o[3]).intValue());
            }
        } else if (evt == EVT_SEND_OK) {
            String[] o = (String[]) data;
            if (o[0] != null && o[0].length() > 0) {
                markSentEverywhere(o[0], o[1]);
            }
        } else if (evt == EVT_SEND_FAIL) {
            String[] o = (String[]) data;
            if (o[0] != null && o[0].length() > 0) {
                markFailedEverywhere(o[0], o[1]);
            } else {
                uiAlert(o[1]);
            }
        } else if (evt == EVT_ACCOUNT_RESET) {
            clearAccountData();
            midlet.getUI().reset(new HomeScreen());
        } else if (evt == EVT_BYE) {
            markAllPendingFailed();
            status = Presence.OFFLINE;
            // 自动重连由 OneBotWs 负责。联系人/群保留:重连探活账号没变时直接复用,
            // 不重新拉列表;账号变了会在 handleLogin 里走完整加载。
        }
        midlet.getUI().dispatchEvent(evt, data);
    }

    private void applyCategories(Hashtable catOf) {
        for (int i = 0; i < friends.size(); i++) {
            Friend f = (Friend) friends.elementAt(i);
            Object c = catOf.get(new Long(f.id));
            if (c != null) {
                f.category = (String) c;
            }
        }
        saveFriendsLater();
    }

    private void markSentEverywhere(String localId, String messageId) {
        for (Enumeration e = chats.elements(); e.hasMoreElements();) {
            ((ChatScreen) e.nextElement()).markSent(localId, messageId);
        }
    }

    private void markFailedEverywhere(String localId, String why) {
        for (Enumeration e = chats.elements(); e.hasMoreElements();) {
            ((ChatScreen) e.nextElement()).markSendFailed(localId, why);
        }
    }

    // ---------------- 最近联系人 ----------------

    /**
     * get_recent_contact 是非标准扩展,只用来在冷启动时给"有新消息"一个近似:
     * 远端最后消息时间 > 本地 lastSeen 就标一下,不冒充准确未读数。
     * 协议端不支持时 done(false),静默忽略 —— 和分组探测一样,不做降级提示。
     */
    private void probeRecentContacts() {
        final HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = dataEpoch;
        final Vector acc = new Vector();
        a.getRecentContact(20, new Api.Sink() {
            public void consume(Json.Reader r) throws java.io.IOException {
                if (r.skipWs() != '[') {
                    r.parseValue();
                    return;
                }
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) throws java.io.IOException {
                        Hashtable h = Json.map(v);
                        if (h == null) {
                            return;
                        }
                        long gid = Json.lng(h, "group_id");
                        long uid = Json.lng(h, "user_id");
                        String type = Json.str(h, "type");
                        boolean group = gid != 0 || "group".equals(type);
                        long id = group ? gid : uid;
                        if (id == 0) {
                            return;
                        }
                        Hashtable last = Json.map(h, "lastest_msg");
                        if (last == null) {
                            last = Json.map(h, "last_msg");
                        }
                        long t = last == null ? 0 : Json.lng(last, "time");
                        String pv = last == null ? "" : Json.str(last, "raw_message");
                        if (t == 0) {
                            t = Json.lng(h, "time");
                        }
                        if (pv.length() == 0) {
                            pv = Json.str(h, "preview");
                        }
                        if (group && pv.length() > 0) {
                            // 群预览统一带发送者;最近联系人接口若给了 sender 就补前缀。
                            Hashtable sender = last == null ? null : Json.map(last, "sender");
                            if (sender == null) {
                                sender = Json.map(h, "sender");
                            }
                            String who = Json.str(sender, "card");
                            if (who.length() == 0) {
                                who = Json.str(sender, "nickname");
                            }
                            if (who.length() > 0) {
                                pv = who + ": " + pv;
                            }
                        }
                        Conversation c = new Conversation(Friend.key(id,
                                group ? Friend.KIND_GROUP : Friend.KIND_PRIVATE));
                        c.time = t;
                        c.setPreview(pv);
                        acc.addElement(c);
                    }
                });
            }

            public void done(boolean ok, String message) {
                if (epoch == dataEpoch && ok) {
                    postEvent(EVT_RECENT, acc);
                }
            }
        });
    }

    private void mergeRecent(Vector remote) {
        if (remote == null) {
            return;
        }
        for (int i = 0; i < remote.size(); i++) {
            Conversation r = (Conversation) remote.elementAt(i);
            if (r.key.length() == 0) {
                continue;
            }
            Conversation c = (Conversation) conversations.get(r.key);
            if (c == null) {
                c = new Conversation(r.key);
                c.setPreview(r.preview);
                c.time = r.time;
                c.hasNew = r.time > 0;
                conversations.put(c.key, c);
            } else {
                if (r.time > c.time) {
                    c.time = r.time;
                    if (r.preview.length() > 0) {
                        c.setPreview(r.preview);
                    }
                }
                if (r.time > c.lastSeen) {
                    c.hasNew = true;
                }
            }
        }
        saveChatsLater();
    }

    /**
     * 拉账号收藏表情(fetch_custom_face,非标准扩展)。
     * 返回的是图片 URL 列表;发送时直接把 URL 塞进 image 段,不做 base64。
     * 不支持时 done(false),保留 RMS 里已有的缓存,面板不假装有数据。
     */
    public void requestFavoriteFaces() {
        if (favoritesLoading) {
            return;
        }
        final HttpApi a = http;
        if (a == null) {
            return;
        }
        final int epoch = accountEpoch;
        favoritesLoading = true;
        final Vector acc = new Vector();
        a.fetchCustomFace(50, new Api.Sink() {
            public void consume(Json.Reader r) throws java.io.IOException {
                if (r.skipWs() != '[') {
                    r.parseValue();
                    return;
                }
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) throws java.io.IOException {
                        if (v instanceof String) {
                            String url = (String) v;
                            if (url.length() > 0) {
                                acc.addElement(url);
                            }
                            return;
                        }
                        Hashtable h = Json.map(v);
                        if (h != null) {
                            String url = Json.str(h, "url");
                            if (url.length() > 0) {
                                acc.addElement(url);
                            }
                        }
                    }
                });
            }

            public void done(boolean ok, String message) {
                if (epoch != accountEpoch) {
                    return;
                }
                favoritesLoading = false;
                favoritesLoaded = true;
                if (ok) {
                    postAccountEvent(EVT_FAVORITES, acc, epoch);
                }
            }
        });
    }

    // ---------------- 落盘(放后台线程,别卡 UI) ----------------

    private static final int SAVE_FRIENDS = 1;
    private static final int SAVE_GROUPS = 2;
    private static final int SAVE_SELF = 3;
    private static final int SAVE_CHATS = 4;
    private static final int SAVE_FACES = 5;
    private static final int SAVE_CLEAR = 6;

    private static final class SaveJob {
        final int kind;
        final Vector lines;
        final int epoch;
        boolean done;
        boolean waiter;

        SaveJob(int kind, Vector lines, int epoch) {
            this.kind = kind;
            this.lines = lines;
            this.epoch = epoch;
        }
    }

    private void enqueueSave(int kind, Vector lines, boolean wait) {
        SaveJob job = new SaveJob(kind, lines, saveEpoch);
        job.waiter = wait;
        synchronized (saveLock) {
            // 同类写入还没开始就只保留最新快照:写盘慢时队列不会无限积压。
            if (kind != SAVE_CLEAR) {
                for (int i = 0; i < saveQueue.size(); i++) {
                    SaveJob old = (SaveJob) saveQueue.elementAt(i);
                    if (old.kind == kind && old.epoch == saveEpoch && !old.waiter) {
                        saveQueue.removeElementAt(i);
                        i--;
                    }
                }
            }
            if (saveThread == null) {
                saveThread = new Thread(new Runnable() {
                    public void run() {
                        saveLoop();
                    }
                });
                saveThread.start();
            }
            saveQueue.addElement(job);
            saveLock.notifyAll();
        }
        if (wait) {
            synchronized (job) {
                while (!job.done) {
                    try {
                        job.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }
    }

    private void saveLoop() {
        while (true) {
            SaveJob job;
            synchronized (saveLock) {
                while (saveQueue.size() == 0) {
                    try {
                        saveLock.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                job = (SaveJob) saveQueue.elementAt(0);
                saveQueue.removeElementAt(0);
            }
            try {
                if (job.kind == SAVE_CLEAR) {
                    Rms.clearAccountData();
                } else if (job.epoch == saveEpoch) {
                    if (job.kind == SAVE_FRIENDS) {
                        Rms.saveFriendLines(job.lines);
                    } else if (job.kind == SAVE_GROUPS) {
                        Rms.saveGroupLines(job.lines);
                    } else if (job.kind == SAVE_SELF) {
                        Rms.saveSelfLines(job.lines);
                    } else if (job.kind == SAVE_CHATS) {
                        Rms.saveChatLines(job.lines);
                    } else if (job.kind == SAVE_FACES) {
                        Rms.saveFaceLines(job.lines);
                    }
                }
            } finally {
                synchronized (job) {
                    job.done = true;
                    job.notifyAll();
                }
            }
        }
    }

    /** 落盘上限 300 时的保留顺序:置顶优先,同状态内按最后时间倒序。 */
    private static boolean shouldComeBefore(Conversation a, Conversation b) {
        if (a.pinned != b.pinned) {
            return a.pinned;
        }
        return a.time > b.time;
    }

    private Vector snapshotChatLines() {
        Vector conversationsCopy = new Vector();
        for (Enumeration e = conversations.elements(); e.hasMoreElements();) {
            conversationsCopy.addElement(e.nextElement());
        }
        // 置顶优先、其余最近的先保留:save 上限 300,不能按 Hashtable 枚举顺序随便截断。
        for (int i = 1; i < conversationsCopy.size(); i++) {
            Conversation cur = (Conversation) conversationsCopy.elementAt(i);
            int j = i - 1;
            while (j >= 0 && shouldComeBefore(cur,
                    (Conversation) conversationsCopy.elementAt(j))) {
                conversationsCopy.setElementAt(conversationsCopy.elementAt(j), j + 1);
                j--;
            }
            conversationsCopy.setElementAt(cur, j + 1);
        }
        Vector lines = new Vector();
        for (int i = 0; i < conversationsCopy.size() && i < 300; i++) {
            lines.addElement(((Conversation) conversationsCopy.elementAt(i)).toLine());
        }
        return lines;
    }

    private void saveFavoritesLater() {
        Vector lines = new Vector();
        for (int i = 0; i < favoriteFaces.size() && i < 200; i++) {
            lines.addElement(favoriteFaces.elementAt(i));
        }
        enqueueSave(SAVE_FACES, lines, false);
    }

    private void saveChatsLater() {
        long now = System.currentTimeMillis();
        if (now - lastChatSaveAt >= CHAT_SAVE_DELAY_MS) {
            lastChatSaveAt = now;
            chatSaveDirty = false;
            enqueueSave(SAVE_CHATS, snapshotChatLines(), false);
            return;
        }
        chatSaveDirty = true;
        scheduleChatSave();
    }

    private void scheduleChatSave() {
        if (chatSaveScheduled) {
            return;
        }
        chatSaveScheduled = true;
        try {
            new Thread(new Runnable() {
                public void run() {
                    try {
                        Thread.sleep(CHAT_SAVE_DELAY_MS);
                    } catch (InterruptedException ignored) {
                    }
                    try {
                        display.callSerially(new Runnable() {
                            public void run() {
                                chatSaveScheduled = false;
                                if (chatSaveDirty) {
                                    chatSaveDirty = false;
                                    lastChatSaveAt = System.currentTimeMillis();
                                    enqueueSave(SAVE_CHATS, snapshotChatLines(), false);
                                }
                            }
                        });
                    } catch (Throwable ignored) {
                        chatSaveScheduled = false;
                    }
                }
            }).start();
        } catch (Throwable t) {
            chatSaveScheduled = false;
            chatSaveDirty = false;
            lastChatSaveAt = System.currentTimeMillis();
            enqueueSave(SAVE_CHATS, snapshotChatLines(), false);
        }
    }

    /** destroy/pause 前同步落一次,并等待队列里所有旧任务完成 */
    public void flushChatsNow() {
        chatSaveDirty = false;
        lastChatSaveAt = System.currentTimeMillis();
        enqueueSave(SAVE_CHATS, snapshotChatLines(), true);
    }

    private void saveSelfLater() {
        Vector lines = new Vector();
        lines.addElement(qq + "\t" + (user == null ? "" : user));
        enqueueSave(SAVE_SELF, lines, false);
    }

    private void saveFriendsLater() {
        Vector lines = new Vector();
        for (int i = 0; i < friends.size() && i < Rms.MAX_RECORDS; i++) {
            lines.addElement(((Friend) friends.elementAt(i)).toLine());
        }
        enqueueSave(SAVE_FRIENDS, lines, false);
    }

    private void saveGroupsLater() {
        Vector lines = new Vector();
        for (int i = 0; i < groups.size() && i < Rms.MAX_RECORDS; i++) {
            lines.addElement(((Group) groups.elementAt(i)).toLine());
        }
        enqueueSave(SAVE_GROUPS, lines, false);
    }

    private void clearAccountData() {
        saveEpoch++;
        chatSaveDirty = false;
        enqueueSave(SAVE_CLEAR, null, true);
        friends.removeAllElements();
        groups.removeAllElements();
        chats.clear();
        chatOrder.removeAllElements();
        conversations.clear();
        favoriteFaces.removeAllElements();
        qq = 0;
        user = null;
        status = Presence.OFFLINE;
        versionInfo = "";
        selfVerified = false;
        restoreCacheOnLogin = false;
        fullLoaded = false;
        friendsLoaded = false;
        groupsLoaded = false;
        favoritesLoaded = false;
        favoritesLoading = false;
        demoMode = false;
    }

    // ---------------- 演示模式 ----------------

    /**
     * 离线演示数据:不连协议端也能把界面走一遍。
     * 由 MANIFEST 的 J2QQ-Demo: true 触发。
     */
    public void seedDemo() {
        demoMode = true;
        user = "演示账号";
        qq = 100000001L;
        status = Presence.ONLINE;

        Friend f1 = new Friend(200000001L, Friend.KIND_PRIVATE, "小明");
        f1.unread = 3;
        Friend f2 = new Friend(200000002L, Friend.KIND_PRIVATE, "小红");
        Friend f3 = new Friend(200000003L, Friend.KIND_PRIVATE, "阿强");
        Group g1 = new Group(300000001L, "技术交流群", 12);
        friends.addElement(f1);
        friends.addElement(f2);
        friends.addElement(f3);
        groups.addElement(g1);

        long t = System.currentTimeMillis() / 1000;
        ChatScreen c1 = getChat(f1.key());
        Message m1 = new Message("你好!这是 J2QQ 的离线演示模式", false);
        m1.time = t - 600;
        m1.sender = "小明";
        c1.addMessage(m1);
        Message m2 = new Message("不连协议端,所有界面都可以随便点", true);
        m2.time = t - 540;
        c1.addMessage(m2);
        Message m3 = new Message("气泡、时间戳、表情面板、撤回都在这里", false);
        m3.time = t - 480;
        m3.sender = "小明";
        c1.addMessage(m3);
        c1.addSystemLine("小明 戳了戳你");

        ChatScreen cg = getChat(g1.toFriend().key());
        Message gm = new Message("欢迎加入本群!", false);
        gm.time = t - 900;
        gm.sender = "群主";
        gm.senderId = 200000009L;
        cg.addMessage(gm);
    }
}
