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

    /** 上限:防止异常数据把 RMS 撑爆(真实账号远达不到) */
    private static final int MAX_RECORDS = 4000;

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

    // ---------------- 底层 ----------------

    private static boolean writeAll(String name, Vector lines) {
        synchronized (LOCK) {
            clear(name);
            RecordStore rs = null;
            try {
                rs = RecordStore.openRecordStore(name, true);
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
            Vector out = new Vector();
            RecordStore rs = null;
            try {
                rs = RecordStore.openRecordStore(name, false);
                int n = rs.getNumRecords();
                if (n > MAX_RECORDS) {
                    n = MAX_RECORDS;
                }
                for (int id = 1; id <= n; id++) {
                    try {
                        byte[] d = rs.getRecord(id);
                        if (d != null && d.length > 0) {
                            out.addElement(new String(d, "UTF-8"));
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
            return out;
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
