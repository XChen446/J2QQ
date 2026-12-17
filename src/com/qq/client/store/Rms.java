package com.qq.client.store;

import java.util.Vector;

import javax.microedition.rms.RecordStore;

import com.qq.client.model.Conversation;
import com.qq.client.model.Friend;
import com.qq.client.model.Group;

/**
 * 记录存储(RMS):好友、群、自身信息。
 *
 * 为什么一条记录存一个对象,而不是把整个列表序列化成一条:
 * RMS 的单条记录长度是实现相关的(不少机型 64KB),而 get_friend_list 没有
 * 分页,真实账号几百好友就是几十 KB 起。一条一对象既绕开上限,
 * 也让"某个好友读坏了"只影响那一条。
 *
 * 这里只负责字节搬运,行的编解码在 model 层(Friend.toLine / fromLine),
 * 那样编解码能在桌面 JDK 上被自测覆盖,而 RecordStore 不能。
 */
public final class Rms {

    private static final String STORE_FRIENDS = "j2qq_friends";
    private static final String STORE_GROUPS = "j2qq_groups";
    private static final String STORE_SELF = "j2qq_self";
    private static final String STORE_CHATS = "j2qq_chats";
    private static final String STORE_FACES = "j2qq_faces";
    /** 记录缓存属于哪个上游地址;冷启动时用来判断缓存是否还能用 */
    private static final String STORE_META = "j2qq_meta";
    /** 清库标记:先写 1,所有账号库清完才删;中断后下次启动可继续清 */
    private static final String STORE_INVALID = "j2qq_invalid";

    /** 上限:防止异常数据把 RMS 撑爆(真实账号远达不到) */
    public static final int MAX_RECORDS = 4000;

    /** 串行化所有 RecordStore 读写:保存线程是各自 new 的,同 store 并发会互相踩 */
    private static final Object LOCK = new Object();

    private Rms() {
    }

    // ---------------- 好友 ----------------

    public static void saveFriends(Vector friends) {
        Vector lines = new Vector();
        if (friends != null) {
            for (int i = 0; i < friends.size() && i < MAX_RECORDS; i++) {
                Object o = friends.elementAt(i);
                if (o instanceof Friend) {
                    lines.addElement(((Friend) o).toLine());
                }
            }
        }
        writeAll(STORE_FRIENDS, lines);
    }

    public static Vector loadFriends() {
        Vector out = new Vector();
        Vector lines = readAll(STORE_FRIENDS);
        for (int i = 0; i < lines.size(); i++) {
            Friend f = Friend.fromLine((String) lines.elementAt(i));
            if (f != null) {
                out.addElement(f);
            }
        }
        return out;
    }

    // ---------------- 群 ----------------

    public static void saveGroups(Vector groups) {
        Vector lines = new Vector();
        if (groups != null) {
            for (int i = 0; i < groups.size() && i < MAX_RECORDS; i++) {
                Object o = groups.elementAt(i);
                if (o instanceof Group) {
                    lines.addElement(((Group) o).toLine());
                }
            }
        }
        writeAll(STORE_GROUPS, lines);
    }

    public static Vector loadGroups() {
        Vector out = new Vector();
        Vector lines = readAll(STORE_GROUPS);
        for (int i = 0; i < lines.size(); i++) {
            Group g = Group.fromLine((String) lines.elementAt(i));
            if (g != null) {
                out.addElement(g);
            }
        }
        return out;
    }

    // ---------------- 会话列表 ----------------

    public static void saveChats(Vector conversations) {
        Vector lines = new Vector();
        if (conversations != null) {
            for (int i = 0; i < conversations.size() && i < 300; i++) {
                Object o = conversations.elementAt(i);
                if (o instanceof Conversation) {
                    lines.addElement(((Conversation) o).toLine());
                }
            }
        }
        writeAll(STORE_CHATS, lines);
    }

    public static Vector loadChats() {
        Vector out = new Vector();
        Vector lines = readAll(STORE_CHATS);
        for (int i = 0; i < lines.size(); i++) {
            Conversation c = Conversation.fromLine((String) lines.elementAt(i));
            if (c != null) {
                out.addElement(c);
            }
        }
        return out;
    }

    // ---------------- 收藏表情(URL) ----------------

    public static void saveFaces(Vector urls) {
        Vector lines = new Vector();
        if (urls != null) {
            for (int i = 0; i < urls.size() && i < 200; i++) {
                Object o = urls.elementAt(i);
                if (o instanceof String) {
                    lines.addElement((String) o);
                }
            }
        }
        writeAll(STORE_FACES, lines);
    }

    public static Vector loadFaces() {
        Vector out = new Vector();
        Vector lines = readAll(STORE_FACES);
        for (int i = 0; i < lines.size(); i++) {
            out.addElement(lines.elementAt(i));
        }
        return out;
    }

    // ---------------- 自身 ----------------

    /** 存 self_id 与显示名。返回 false 表示写失败(不影响使用) */
    public static boolean saveSelf(long selfId, String nickname) {
        Vector lines = new Vector();
        lines.addElement(selfId + "\t" + (nickname == null ? "" : nickname));
        return writeAll(STORE_SELF, lines);
    }

    /** 返回 {Long selfId, String nickname};没有则 null */
    public static Object[] loadSelf() {
        Vector lines = readAll(STORE_SELF);
        if (lines.size() == 0) {
            return null;
        }
        String line = (String) lines.elementAt(0);
        int t = line.indexOf('\t');
        if (t < 0) {
            return null;
        }
        try {
            long id = Long.parseLong(line.substring(0, t));
            return new Object[] { new Long(id), line.substring(t + 1) };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---------------- 快照行(由调用方在状态线程生成,写线程只搬运) ----------------

    public static boolean saveFriendLines(Vector lines) {
        return writeAll(STORE_FRIENDS, limit(lines, MAX_RECORDS));
    }

    public static boolean saveGroupLines(Vector lines) {
        return writeAll(STORE_GROUPS, limit(lines, MAX_RECORDS));
    }

    public static boolean saveChatLines(Vector lines) {
        return writeAll(STORE_CHATS, limit(lines, 300));
    }

    public static boolean saveFaceLines(Vector lines) {
        return writeAll(STORE_FACES, limit(lines, 200));
    }

    public static boolean saveSelfLines(Vector lines) {
        return writeAll(STORE_SELF, limit(lines, 1));
    }

    public static boolean saveUpstream(String url) {
        Vector v = new Vector();
        v.addElement(url == null ? "" : url);
        return writeAll(STORE_META, v);
    }

    public static String loadUpstream() {
        Vector v = readAll(STORE_META);
        return v.size() > 0 ? (String) v.elementAt(0) : "";
    }

    public static boolean hasInvalidMarker() {
        return readAll(STORE_INVALID).size() > 0;
    }

    /** 是否残留任何账号数据(用于 self 缺失时识别旧孤岛缓存)。 */
    public static boolean hasAccountData() {
        synchronized (LOCK) {
            return readAll(STORE_SELF).size() > 0
                    || readAll(STORE_CHATS).size() > 0
                    || readAll(STORE_FRIENDS).size() > 0
                    || readAll(STORE_GROUPS).size() > 0
                    || readAll(STORE_FACES).size() > 0;
        }
    }

    /** 删除所有账号相关缓存(切换上游/账号/退出登录时用)。 */
    public static void clearAccountData() {
        synchronized (LOCK) {
            Vector mark = new Vector();
            mark.addElement("1");
            writeAll(STORE_INVALID, mark); // 先留标记;中途掉电下次继续清
            // 先删派生的聊天/表情,再删联系人,self 最后:残留时仍能识别旧账号。
            clear(STORE_CHATS);
            clear(STORE_FACES);
            clear(STORE_FRIENDS);
            clear(STORE_GROUPS);
            clear(STORE_SELF);
            clear(STORE_INVALID);
        }
    }

    private static Vector limit(Vector lines, int max) {
        Vector out = new Vector();
        if (lines == null) {
            return out;
        }
        for (int i = 0; i < lines.size() && i < max; i++) {
            out.addElement(lines.elementAt(i));
        }
        return out;
    }

    // ---------------- 底层 ----------------

    private static final String HEADER_PREFIX = "#J2QQ-CACHE 1\t";

    /**
     * 写一份可校验快照:第一条记录是 "记录数" 头,后面是数据。
     * 中断/部分写入时读端看到数量不匹配,整份丢弃(缓存可重建),不会把半份当完整。
     */
    private static boolean writeAll(String name, Vector lines) {
        synchronized (LOCK) {
            clear(name);
            RecordStore rs = null;
            try {
                rs = RecordStore.openRecordStore(name, true);
                byte[] h = (HEADER_PREFIX + lines.size()).getBytes("UTF-8");
                rs.addRecord(h, 0, h.length);
                for (int i = 0; i < lines.size(); i++) {
                    byte[] d = ((String) lines.elementAt(i)).getBytes("UTF-8");
                    rs.addRecord(d, 0, d.length);
                }
                return true;
            } catch (Throwable t) {
                return false;
            } finally {
                close(rs);
            }
        }
    }

    private static Vector readAll(String name) {
        synchronized (LOCK) {
            Vector raw = new Vector();
            RecordStore rs = null;
            try {
                rs = RecordStore.openRecordStore(name, false);
                int n = rs.getNumRecords();
                if (n > MAX_RECORDS + 1) {
                    n = MAX_RECORDS + 1;
                }
                for (int id = 1; id <= n; id++) {
                    try {
                        byte[] d = rs.getRecord(id);
                        if (d != null && d.length > 0) {
                            raw.addElement(new String(d, "UTF-8"));
                        }
                    } catch (Throwable skipped) {
                        // 单条坏了就跳过,不要把整个列表拖没
                    }
                }
            } catch (Throwable t) {
                // 首次运行没有这个 store
            } finally {
                close(rs);
            }
            if (raw.size() == 0) {
                return raw;
            }
            String first = (String) raw.elementAt(0);
            if (first.startsWith(HEADER_PREFIX)) {
                int expected;
                try {
                    expected = Integer.parseInt(first.substring(HEADER_PREFIX.length()));
                } catch (Throwable t) {
                    return new Vector();
                }
                if (expected != raw.size() - 1) {
                    return new Vector(); // 半份快照:丢弃,等下一次完整保存
                }
                Vector out = new Vector();
                for (int i = 1; i < raw.size(); i++) {
                    out.addElement(raw.elementAt(i));
                }
                return out;
            }
            return raw; // 旧版本没有头:兼容读取
        }
    }

    private static void clear(String name) {
        try {
            RecordStore.deleteRecordStore(name);
        } catch (Throwable ignored) {
        }
    }

    private static void close(RecordStore rs) {
        if (rs != null) {
            try {
                rs.closeRecordStore();
            } catch (Throwable ignored) {
            }
        }
    }
}
