package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.UpdateCheck;
import com.qq.client.model.Friend;
import com.qq.client.model.Group;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.UI;

/** 标签页基类 */
abstract class Tab {

    protected final HomeScreen home;
    protected final Session session;
    protected int x, y, width, height;

    Tab(HomeScreen h, Session s) {
        home = h;
        session = s;
    }

    void setBounds(int x, int y, int w, int h) {
        this.x = x;
        this.y = y;
        width = w;
        height = h;
    }

    void onShow() {
    }

    void onHide() {
    }

    void onEvent(int evt, Object data) {
    }

    void onSoftKey() {
    }

    void keyPressed(int keyCode) {
    }

    abstract void paint(Graphics g);

    void pointerPressed(int px, int py) {
    }

    void pointerDragged(int px, int py) {
    }

    void pointerReleased(int px, int py) {
    }

    void repaint() {
        home.repaint();
    }
}

/** 卡片式滚动行列表:支持拖动滚动与点按选择 */
abstract class RowList {

    int x, y, width, height;
    int rowH = 58;
    int scrollPx = 0;
    int sel = -1;
    String emptyText = "暂无内容";
    final Vector rows = new Vector();
    private final Tab owner;

    /** 仅需要长按菜单的列表(消息列表)打开;其他列表保持长按等于点按的旧行为。 */
    boolean longPressEnabled = false;
    private static final long LONG_PRESS_MS = 500;
    private long pressMs;
    private int pressY = -1;
    private int pressX = -1;
    private int pressScroll = 0;
    private int pressIdx = -1;
    private boolean dragged = false;

    RowList(Tab owner) {
        this.owner = owner;
    }

    abstract void paintRow(Graphics g, Object row, int idx, int ry, boolean selected);

    abstract void tapRow(Object row);

    /** 长按同一行;只有 longPressEnabled 的列表会调用。 */
    void longPressRow(Object row) {
    }

    int size() {
        return rows.size();
    }

    void clear() {
        rows.removeAllElements();
        scrollPx = 0;
        sel = -1;
    }

    void add(Object o) {
        rows.addElement(o);
    }

    Object get(int i) {
        return i >= 0 && i < rows.size() ? rows.elementAt(i) : null;
    }

    private int maxScroll() {
        int m = rows.size() * rowH - height;
        return m < 0 ? 0 : m;
    }

    void paint(Graphics g, int screenW, int screenH) {
        if (width <= 0 || height <= 0) {
            return;
        }
        UI.card(g, x, y, width, height);
        g.clipRect(x + 1, y + 1, width - 2, height - 2);
        if (rows.size() == 0) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(UI.cut(emptyText, 20), x + width / 2,
                    y + height / 2 - UI.F_SMALL.getHeight() / 2, Graphics.TOP | Graphics.HCENTER);
        } else {
            int first = scrollPx / rowH;
            int y0 = y - (scrollPx % rowH);
            for (int i = first; i < rows.size(); i++) {
                int ry = y0 + (i - first) * rowH;
                if (ry > y + height) {
                    break;
                }
                paintRow(g, rows.elementAt(i), i, ry, i == sel);
            }
        }
        g.setClip(0, 0, screenW, screenH);
        int total = rows.size() * rowH;
        if (total > height && height > 20) {
            int bh = Math.max(16, height * height / total);
            int by = y + (height - bh) * scrollPx / Math.max(1, total - height);
            g.setColor(0xCFD9E3);
            g.fillRoundRect(x + width - 5, by, 3, bh, 2, 2);
        }
    }

    private int rowAt(int px, int py) {
        if (px < x || px >= x + width || py < y || py >= y + height) {
            return -1;
        }
        int rel = py - y + scrollPx;
        if (rel < 0) {
            return -1;
        }
        int idx = rel / rowH;
        if (idx < 0 || idx >= rows.size()) {
            return -1;
        }
        int rowTop = y - scrollPx + idx * rowH;
        if (py < rowTop || py >= rowTop + rowH) {
            return -1;
        }
        return idx;
    }

    boolean pointerPressed(int px, int py) {
        if (px < x || px >= x + width || py < y || py >= y + height) {
            return false;
        }
        pressY = py;
        pressX = px;
        pressScroll = scrollPx;
        pressIdx = rowAt(px, py);
        pressMs = System.currentTimeMillis();
        dragged = false;
        if (pressIdx >= 0) {
            sel = pressIdx;
        }
        owner.repaint();
        return true;
    }

    void drag(int px, int py) {
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -4 || d > 4 || Math.abs(px - pressX) > 4
                || px < x || px >= x + width || py < y || py >= y + height) {
            dragged = true;
        }
        if (dragged) {
            scrollPx = pressScroll + d;
            if (scrollPx < 0) {
                scrollPx = 0;
            }
            if (scrollPx > maxScroll()) {
                scrollPx = maxScroll();
            }
            owner.repaint();
        }
    }

    void release(int px, int py) {
        if (pressY >= 0 && !dragged && pressIdx >= 0 && pressIdx < rows.size()
                && rowAt(px, py) == pressIdx) {
            if (longPressEnabled
                    && System.currentTimeMillis() - pressMs >= LONG_PRESS_MS) {
                longPressRow(rows.elementAt(pressIdx));
            } else {
                tapRow(rows.elementAt(pressIdx));
            }
        }
        pressY = -1;
        pressIdx = -1;
    }
}

// ==================== 消息 ====================

class MsgRow {
    String key;
    String name;
    boolean group;
    String preview;
    long time;
    int unread;
    boolean hasNew;
    boolean pinned;
    boolean muted;
}

class MsgTab extends Tab {

    private final Vector data = new Vector();
    private final RowList list;

    MsgTab(HomeScreen h, Session s) {
        super(h, s);
        list = new RowList(this) {
            void paintRow(Graphics g, Object row, int idx, int ry, boolean selected) {
                paintMsgRow(g, row, ry, selected);
            }

            void tapRow(Object row) {
                MsgRow r = (MsgRow) row;
                session.clearUnread(r.key);
                home.push(session.getChat(r.key));
                rebuild();
            }

            void longPressRow(Object row) {
                MsgRow r = (MsgRow) row;
                home.showConversationMenu(r.key, r.pinned, r.muted);
            }
        };
        list.rowH = 60;
        list.longPressEnabled = true;
    }

    /** 置顶状态变化后回到列表顶部,让用户立刻看到被置顶的条目。 */
    void onPinChanged() {
        list.scrollPx = 0;
        rebuild();
    }

    void setBounds(int x, int y, int w, int h) {
        super.setBounds(x, y, w, h);
        list.x = x;
        list.y = y;
        list.width = width;
        list.height = height;
    }

    void onShow() {
        rebuild();
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_MSG || evt == Session.EVT_SEND_OK
                || evt == Session.EVT_SEND_FAIL || evt == Session.EVT_RECALL
                || evt == Session.EVT_FL || evt == Session.EVT_GL
                || evt == Session.EVT_RECENT) {
            rebuild();
        }
    }

    /**
     * 只列出"真的聊过"的会话。
     * 旧版是遍历整个好友列表给每个人建一个窗口,几百个好友就是几百个 Screen
     * —— 在 CLDC 的堆里那是实打实的几十上百 KB。
     */
    private void rebuild() {
        data.removeAllElements();
        Vector keys = session.conversationKeys();
        for (int i = 0; i < keys.size(); i++) {
            String key = (String) keys.elementAt(i);
            MsgRow r = new MsgRow();
            r.key = key;
            r.name = session.displayName(key);
            r.group = session.isGroup(key);
            r.unread = session.getUnread(key);
            r.preview = session.getPreview(key);
            r.time = session.getLastTime(key);
            r.hasNew = session.hasNew(key);
            r.pinned = session.isPinned(key);
            r.muted = session.isMuted(key);
            data.addElement(r);
        }
        sortRows();
        list.clear();
        for (int i = 0; i < data.size(); i++) {
            list.add(data.elementAt(i));
        }
        list.emptyText = "还没有会话,去『好友』或『群』发起一个";
        repaint();
    }

    private static long sortKey(MsgRow r) {
        long time;
        if (r.time > 0) {
            time = r.time;
        } else {
            time = r.unread > 0 ? 1 : 0;
        }
        // 置顶始终排在最前;置顶组内部仍按最后时间倒序
        return (r.pinned ? 0x4000000000000000L : 0L) + time;
    }

    /** 按时间倒序的稳定归并排序:CLDC 没有 Arrays.sort/Collections.sort。 */
    private void sortRows() {
        int n = data.size();
        if (n < 2) {
            return;
        }
        Vector src = data;
        Vector dst = new Vector(n);
        for (int i = 0; i < n; i++) {
            dst.addElement(null);
        }
        for (int width = 1; width < n; width *= 2) {
            for (int start = 0; start < n; start += 2 * width) {
                int mid = Math.min(start + width, n);
                int end = Math.min(start + 2 * width, n);
                int l = start;
                int rr = mid;
                int k = start;
                while (l < mid && rr < end) {
                    MsgRow a = (MsgRow) src.elementAt(l);
                    MsgRow b = (MsgRow) src.elementAt(rr);
                    if (sortKey(a) >= sortKey(b)) {
                        dst.setElementAt(a, k++);
                        l++;
                    } else {
                        dst.setElementAt(b, k++);
                        rr++;
                    }
                }
                while (l < mid) {
                    dst.setElementAt(src.elementAt(l++), k++);
                }
                while (rr < end) {
                    dst.setElementAt(src.elementAt(rr++), k++);
                }
            }
            Vector tmp = src;
            src = dst;
            dst = tmp;
        }
        if (src != data) {
            data.removeAllElements();
            for (int i = 0; i < src.size(); i++) {
                data.addElement(src.elementAt(i));
            }
        }
    }

    private void paintMsgRow(Graphics g, Object rowObj, int ry, boolean selected) {
        MsgRow r = (MsgRow) rowObj;
        if (r.pinned) {
            g.setColor(UI.C_PIN_BG);
            g.fillRoundRect(x + 4, ry + 3, width - 8, list.rowH - 6, 10, 10);
        }
        if (selected) {
            g.setColor(UI.C_SEL_BG);
            g.fillRoundRect(x + 4, ry + 3, width - 8, list.rowH - 6, 10, 10);
        }
        int d = 40;
        int ax = x + 12;
        int ay = ry + (list.rowH - d) / 2;
        int col = r.group ? UI.C_QQ : UI.nameColor(r.name);
        if (r.group) {
            AvatarView.drawGroup(g, ax, ay, d, col, r.name, Friend.idOf(r.key));
        } else {
            AvatarView.draw(g, ax, ay, d, col, r.name, Friend.idOf(r.key));
        }
        int tx = ax + d + 10;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(r.name, 9), tx, ry + 10, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String pv = r.preview.length() == 0
                ? (r.group ? "群聊" : "还没有消息") : r.preview;
        g.drawString(UI.cut(pv, 16), tx, ry + 31, Graphics.TOP | Graphics.LEFT);
        if (r.time > 0) {
            g.setColor(UI.C_DIM);
            g.drawString(UI.timeShort(r.time), x + width - 12, ry + 10,
                    Graphics.TOP | Graphics.RIGHT);
        }
        if (r.muted) {
            // 免打扰:红点/数字都降为灰点;未读仍保留,只是不计入 tab 总数
            if (r.unread > 0 || r.hasNew) {
                g.setColor(UI.C_DIM);
                g.fillArc(x + width - 17, ry + 31, 7, 7, 0, 360);
            }
        } else if (r.unread > 0) {
            UI.drawBadge(g, x + width - 12, ry + 28, r.unread);
        } else if (r.hasNew) {
            // 冷启动只能知道"有新消息",没有准确数字:画个点,不冒充未读数
            g.setColor(UI.C_RED);
            g.fillArc(x + width - 17, ry + 31, 7, 7, 0, 360);
        }
        g.setColor(UI.C_LINE);
        g.drawLine(tx, ry + list.rowH - 1, x + width - 12, ry + list.rowH - 1);
    }

    void paint(Graphics g) {
        list.paint(g, home.uiMgr().getWidth(), home.uiMgr().getHeight());
    }

    void pointerPressed(int px, int py) {
        list.pointerPressed(px, py);
    }

    void pointerDragged(int px, int py) {
        list.drag(px, py);
    }

    void pointerReleased(int px, int py) {
        list.release(px, py);
    }

    void onSoftKey() {
        session.refreshAll();
        rebuild();
    }
}

// ==================== 好友 ====================

class FriendsTab extends Tab {

    private final RowList list;
    private int btnX, btnY, btnW, btnH;

    FriendsTab(HomeScreen h, Session s) {
        super(h, s);
        list = new RowList(this) {
            void paintRow(Graphics g, Object row, int idx, int ry, boolean selected) {
                paintFriendRow(g, row, ry, selected);
            }

            void tapRow(Object row) {
                Friend f = (Friend) row;
                session.clearUnread(f.key());
                home.push(session.getChat(f.key()));
            }
        };
        list.rowH = 56;
    }

    void setBounds(int x, int y, int w, int h) {
        super.setBounds(x, y, w, h);
        btnW = 72;
        btnH = 30;
        btnX = x + width - btnW;
        btnY = y;
        list.x = x;
        list.y = y + 40;
        list.width = width;
        list.height = height - 40;
    }

    void onShow() {
        rebuild();
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_FL) {
            rebuild();
        }
    }

    private void rebuild() {
        list.clear();
        for (int i = 0; i < session.friends.size(); i++) {
            list.add(session.friends.elementAt(i));
        }
        list.emptyText = session.connected() || session.demoMode
                ? "还没有好友" : "未连接,点右上角『刷新』";
        repaint();
    }

    private void paintFriendRow(Graphics g, Object rowObj, int ry, boolean selected) {
        Friend f = (Friend) rowObj;
        if (selected) {
            g.setColor(UI.C_SEL_BG);
            g.fillRoundRect(x + 4, ry + 3, width - 8, list.rowH - 6, 10, 10);
        }
        int d = 38;
        int ax = x + 12;
        int ay = ry + (list.rowH - d) / 2;
        AvatarView.draw(g, ax, ay, d, UI.nameColor(f.name), f.name, f.id);
        int tx = ax + d + 10;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(f.name, 10), tx, ry + 10, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        // OneBot 的好友列表没有在线状态,能显示的只有分组(探测到才有)
        String sub = f.category == null || f.category.length() == 0 ? "好友" : f.category;
        if (f.remark != null && f.remark.length() > 0) {
            sub = sub + " · " + Long.toString(f.id);
        }
        g.drawString(UI.cut(sub, 14), tx, ry + 31, Graphics.TOP | Graphics.LEFT);
        UI.drawChevron(g, x + width - 18, ry + list.rowH / 2 - 4, UI.C_OFF);
        g.setColor(UI.C_LINE);
        g.drawLine(tx, ry + list.rowH - 1, x + width - 12, ry + list.rowH - 1);
    }

    void paint(Graphics g) {
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("好友 " + session.friends.size() + " 位", x + 4, y + 8,
                Graphics.TOP | Graphics.LEFT);
        UI.pillOutlined(g, btnX, btnY, btnW, btnH, "刷新");
        list.paint(g, home.uiMgr().getWidth(), home.uiMgr().getHeight());
    }

    void pointerPressed(int px, int py) {
        if (px >= btnX && px <= btnX + btnW && py >= btnY && py <= btnY + btnH) {
            session.refreshAll();
            home.alert("已请求刷新");
            return;
        }
        list.pointerPressed(px, py);
    }

    void pointerDragged(int px, int py) {
        list.drag(px, py);
    }

    void pointerReleased(int px, int py) {
        list.release(px, py);
    }

    void onSoftKey() {
        session.refreshAll();
        rebuild();
    }
}

// ==================== 群 ====================

class GroupsTab extends Tab {

    private final RowList list;
    private int btnX, btnY, btnW, btnH;

    GroupsTab(HomeScreen h, Session s) {
        super(h, s);
        list = new RowList(this) {
            void paintRow(Graphics g, Object row, int idx, int ry, boolean selected) {
                paintGroupRow(g, row, ry, selected);
            }

            void tapRow(Object row) {
                Group g = (Group) row;
                String key = g.toFriend().key();
                session.clearUnread(key);
                home.push(session.getChat(key));
            }
        };
        list.rowH = 56;
    }

    void setBounds(int x, int y, int w, int h) {
        super.setBounds(x, y, w, h);
        btnW = 72;
        btnH = 30;
        btnX = x + width - btnW;
        btnY = y;
        list.x = x;
        list.y = y + 40;
        list.width = width;
        list.height = height - 40;
    }

    void onShow() {
        rebuild();
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_GL) {
            rebuild();
        }
    }

    private void rebuild() {
        list.clear();
        for (int i = 0; i < session.groups.size(); i++) {
            list.add(session.groups.elementAt(i));
        }
        list.emptyText = session.connected() || session.demoMode
                ? "还没有群" : "未连接,点右上角『刷新』";
        repaint();
    }

    private void paintGroupRow(Graphics g, Object rowObj, int ry, boolean selected) {
        Group grp = (Group) rowObj;
        if (selected) {
            g.setColor(UI.C_SEL_BG);
            g.fillRoundRect(x + 4, ry + 3, width - 8, list.rowH - 6, 10, 10);
        }
        int d = 38;
        int ax = x + 12;
        int ay = ry + (list.rowH - d) / 2;
        AvatarView.drawGroup(g, ax, ay, d, UI.C_QQ, grp.groupName, grp.groupId);
        int tx = ax + d + 10;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(grp.groupName, 10), tx, ry + 10, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String sub = grp.memberCount > 0 ? grp.memberCount + " 人" : "群聊";
        g.drawString(sub + " · " + Long.toString(grp.groupId), tx, ry + 31,
                Graphics.TOP | Graphics.LEFT);
        UI.drawChevron(g, x + width - 18, ry + list.rowH / 2 - 4, UI.C_OFF);
        g.setColor(UI.C_LINE);
        g.drawLine(tx, ry + list.rowH - 1, x + width - 12, ry + list.rowH - 1);
    }

    void paint(Graphics g) {
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("群 " + session.groups.size() + " 个", x + 4, y + 8,
                Graphics.TOP | Graphics.LEFT);
        UI.pillOutlined(g, btnX, btnY, btnW, btnH, "刷新");
        list.paint(g, home.uiMgr().getWidth(), home.uiMgr().getHeight());
    }

    void pointerPressed(int px, int py) {
        if (px >= btnX && px <= btnX + btnW && py >= btnY && py <= btnY + btnH) {
            session.requestGroups();
            home.alert("已请求刷新群列表");
            return;
        }
        list.pointerPressed(px, py);
    }

    void pointerDragged(int px, int py) {
        list.drag(px, py);
    }

    void pointerReleased(int px, int py) {
        list.release(px, py);
    }

    void onSoftKey() {
        session.requestGroups();
        rebuild();
    }
}

// ==================== 我的 ====================

class SpaceTab extends Tab {

    private static final String[] TITLES = { "空间动态", "主页动态", "我的空间", "空友爱看" };
    private static final String[] SUBS = {
            "好友的说说、图片和评论",
            "主页原始 feed 与分享卡片",
            "自己的说说、发说说和权限",
            "原始推荐 feed 与推/赞/关注"
    };
    private static final int[] COLORS = { 0x36A3F7, 0x3CB371, 0xF5A623, 0x9B6DFF };
    private static final int ROW_H = 62;
    private static final int HEAD_H = 58;

    private int scrollPx;
    private int pressY = -1;
    private int pressScroll;
    private boolean dragged;
    private int pendingRow = -1;

    SpaceTab(HomeScreen h, Session s) {
        super(h, s);
    }

    void onShow() {
        scrollPx = 0;
    }

    void paint(Graphics g) {
        UI.card(g, x, y, width, HEAD_H);
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString("QQ空间", x + 14, y + 10, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("动态 · 个人空间 · 空友爱看", x + 14, y + 32,
                Graphics.TOP | Graphics.LEFT);

        int ry = y + HEAD_H + 8 - scrollPx;
        for (int i = 0; i < TITLES.length; i++) {
            UI.card(g, x, ry, width, ROW_H - 6);
            g.setColor(COLORS[i]);
            g.fillRoundRect(x + 12, ry + 12, 34, 34, 10, 10);
            g.setFont(UI.F_MED);
            g.setColor(0xFFFFFF);
            g.drawString(TITLES[i].substring(0, 1), x + 29, ry + 18,
                    Graphics.TOP | Graphics.HCENTER);
            g.setColor(UI.C_TEXT);
            g.drawString(TITLES[i], x + 58, ry + 11, Graphics.TOP | Graphics.LEFT);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(SUBS[i], x + 58, ry + 33, Graphics.TOP | Graphics.LEFT);
            UI.drawChevron(g, x + width - 18, ry + 25, UI.C_DIM);
            ry += ROW_H;
        }
    }

    void pointerPressed(int px, int py) {
        pressY = py;
        pressScroll = scrollPx;
        dragged = false;
        pendingRow = -1;
        int ry = y + HEAD_H + 8 - scrollPx;
        for (int i = 0; i < TITLES.length; i++) {
            if (px >= x && px < x + width && py >= ry && py < ry + ROW_H - 6) {
                pendingRow = i;
                return;
            }
            ry += ROW_H;
        }
    }

    void pointerDragged(int px, int py) {
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -5 || d > 5) {
            dragged = true;
        }
        scrollPx = pressScroll + d;
        if (scrollPx < 0) {
            scrollPx = 0;
        }
        int max = HEAD_H + 8 + TITLES.length * ROW_H - height;
        if (max < 0) {
            max = 0;
        }
        if (scrollPx > max) {
            scrollPx = max;
        }
        repaint();
    }

    void pointerReleased(int px, int py) {
        if (!dragged && pendingRow >= 0) {
            int ry = y + HEAD_H + 8 - scrollPx + pendingRow * ROW_H;
            if (px >= x && px < x + width && py >= ry && py < ry + ROW_H - 6) {
                act(pendingRow);
            }
        }
        selfReleasable();
    }

    private void selfReleasable() {
        pressY = -1;
        pendingRow = -1;
    }

    private void act(int idx) {
        if (idx == 0) {
            home.push(new QzoneScreen());
        } else if (idx == 1) {
            home.push(new QzonePublicScreen(true));
        } else if (idx == 2) {
            home.push(new QzoneOwnScreen());
        } else {
            home.push(new QzonePublicScreen());
        }
        repaint();
    }
}

class MeTab extends Tab {

    private static final int ROW_H = 46;
    private static final String[] ROWS = {
            "我的资料", "设置", "诊断", "关于", "退出登录"
    };

    private int scrollPx = 0;
    private int pressY = -1;
    private int pressScroll = 0;
    private boolean dragged = false;
    private int pendingRow = -1;

    MeTab(HomeScreen h, Session s) {
        super(h, s);
    }

    void onShow() {
        scrollPx = 0;
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_OPEN || evt == Session.EVT_BYE
                || evt == Session.EVT_LOGIN_OK || evt == Session.EVT_STATUS
                || evt == Session.EVT_UPDATE) {
            repaint();
        }
    }

    private int contentHeight() {
        return 4 + 104 + 12 + ROWS.length * ROW_H + 8;
    }

    private String connectionText() {
        if (session.demoMode) {
            return "演示模式";
        }
        if (session.isConnecting()) {
            return "正在连接…";
        }
        if (session.connected()) {
            return "已连接" + (session.versionInfo.length() > 0
                    ? " · " + UI.cut(session.versionInfo, 18) : "");
        }
        return "未连接";
    }

    void paint(Graphics g) {
        int contentH = contentHeight();
        int maxScroll = contentH - height;
        if (maxScroll < 0) {
            maxScroll = 0;
        }
        if (scrollPx > maxScroll) {
            scrollPx = maxScroll;
        }
        int cardTop = y + 4 - scrollPx;
        UI.card(g, x, cardTop, width, 104);
        String me = session.user == null ? "" : session.user;
        AvatarView.draw(g, x + 16, cardTop + 24, 56, UI.nameColor(me), me, session.qq);
        g.setFont(UI.F_LARGE);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(me.length() == 0 ? "未登录" : me, 8), x + 86, cardTop + 26,
                Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String line = session.qq > 0 ? Long.toString(session.qq) : "—";
        g.drawString(line, x + 86, cardTop + 50, Graphics.TOP | Graphics.LEFT);
        g.setColor(session.connected() ? UI.C_ONLINE : UI.C_DIM);
        g.drawString(connectionText(), x + 86, cardTop + 70, Graphics.TOP | Graphics.LEFT);

        int listTop = cardTop + 104 + 12;
        UI.card(g, x, listTop, width, ROWS.length * ROW_H);
        g.clipRect(x + 1, y, width - 2, height);
        for (int i = 0; i < ROWS.length; i++) {
            int ry = listTop + i * ROW_H;
            if (ry > y + height) {
                break;
            }
            if (ry + ROW_H < y) {
                continue;
            }
            g.setFont(UI.F_MED);
            g.setColor(i == ROWS.length - 1 ? UI.C_RED : UI.C_TEXT);
            g.drawString(ROWS[i], x + 16, ry + (ROW_H - UI.F_MED.getHeight()) / 2,
                    Graphics.TOP | Graphics.LEFT);
            if (i < ROWS.length - 1) {
                UI.drawChevron(g, x + width - 20, ry + ROW_H / 2 - 4, UI.C_OFF);
                if (i == 3 && UpdateCheck.hasUpdate()) {
                    // 「关于」行:有新版本点个红点
                    g.setColor(UI.C_RED);
                    g.fillArc(x + width - 36, ry + ROW_H / 2 - 4, 8, 8, 0, 360);
                }
                g.setColor(UI.C_LINE);
                g.drawLine(x + 16, ry + ROW_H - 1, x + width - 16, ry + ROW_H - 1);
            }
        }
        g.setClip(0, 0, home.uiMgr().getWidth(), home.uiMgr().getHeight());
    }

    void pointerPressed(int px, int py) {
        pressY = py;
        pressScroll = scrollPx;
        dragged = false;
        pendingRow = -1;
        if (px < x || px > x + width) {
            return;
        }
        int cardTop = y + 4 - scrollPx;
        int listTop = cardTop + 104 + 12;
        int idx = (py - listTop) / ROW_H;
        if (py >= listTop && idx >= 0 && idx < ROWS.length) {
            pendingRow = idx;
        }
    }

    void pointerDragged(int px, int py) {
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -4 || d > 4) {
            dragged = true;
            pendingRow = -1;
        }
        int maxScroll = contentHeight() - height;
        if (maxScroll < 0) {
            maxScroll = 0;
        }
        scrollPx = pressScroll + d;
        if (scrollPx < 0) {
            scrollPx = 0;
        }
        if (scrollPx > maxScroll) {
            scrollPx = maxScroll;
        }
        repaint();
    }

    void pointerReleased(int px, int py) {
        if (!dragged && pendingRow >= 0) {
            act(pendingRow);
        }
        pendingRow = -1;
        pressY = -1;
    }

    private void act(int idx) {
        if (idx == 0) {
            if (session.qq > 0) {
                home.push(new ProfileScreen(Friend.key(session.qq, Friend.KIND_PRIVATE)));
            } else {
                home.alert("还没连上协议端,拿不到自己的资料");
            }
        } else if (idx == 1) {
            home.push(new SettingsScreen());
        } else if (idx == 2) {
            home.alert(diagnostics());
        } else if (idx == 3) {
            final String ver = home.uiMgr().getMidlet().getVersion();
            if (UpdateCheck.hasUpdate()) {
                final String url = UpdateCheck.releaseUrl();
                home.uiMgr().confirm("J2QQ v" + ver + " → v" + UpdateCheck.latest()
                                + "\nJ2ME 客户端 / OneBot 11 应用端"
                                + "\n\n发现新版本,前往 release 页?",
                        new Runnable() {
                            public void run() {
                                try {
                                    home.uiMgr().getMidlet().platformRequest(url);
                                } catch (Throwable t) {
                                    home.uiMgr().alert("无法打开链接:\n" + url);
                                }
                            }
                        }, null);
            } else {
                home.alert("J2QQ v" + ver
                        + "\nJ2ME 客户端 / OneBot 11 应用端"
                        + "\nMIDP 2.0 · CLDC 1.1"
                        + "\n仅供学习交流使用");
            }
        } else {
            home.showLogoutConfirm();
        }
        repaint();
    }

    private String diagnostics() {
        return "好友: " + session.friends.size()
                + " / 群: " + session.groups.size()
                + "\nself_id: " + (session.qq == 0 ? "—" : Long.toString(session.qq))
                + "\n连接: " + connectionText()
                + "\n重连次数: " + session.reconnectCount()
                + "\n上游: " + UI.cut(com.qq.client.Settings.upstreamUrl, 22)
                + "\n事件序列: " + (session.debugTrace.length() == 0 ? "-" : session.debugTrace)
                + "\n异常: " + (session.lastError.length() == 0 ? "-" : UI.cut(session.lastError, 40));
    }
}
