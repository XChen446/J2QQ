package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.TextField;

import com.qq.client.Friend;
import com.qq.client.Session;
import com.qq.client.Settings;
import com.qq.client.net.Protocol;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Field;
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

    void onMenuSelected(int index) {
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

    private int pressY = -1;
    private int pressScroll = 0;
    private boolean dragged = false;

    RowList(Tab owner) {
        this.owner = owner;
    }

    abstract void paintRow(Graphics g, Object row, int idx, int ry, boolean selected);

    abstract void tapRow(Object row);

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

    void addFirst(Object o) {
        rows.insertElementAt(o, 0);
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

    boolean pointerPressed(int px, int py) {
        if (px < x || px > x + width || py < y || py > y + height) {
            return false;
        }
        pressY = py;
        pressScroll = scrollPx;
        dragged = false;
        int idx = (py - y + scrollPx) / rowH;
        if (idx >= 0 && idx < rows.size()) {
            sel = idx;
        }
        owner.repaint();
        return true;
    }

    void drag(int py) {
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -4 || d > 4) {
            dragged = true;
        }
        scrollPx = pressScroll + d;
        if (scrollPx < 0) {
            scrollPx = 0;
        }
        if (scrollPx > maxScroll()) {
            scrollPx = maxScroll();
        }
        owner.repaint();
    }

    void release() {
        if (pressY >= 0 && !dragged && sel >= 0 && sel < rows.size()) {
            tapRow(rows.elementAt(sel));
        }
        pressY = -1;
    }
}

// ==================== 消息 ====================

class MsgRow {
    Friend f;
    String preview;
    long time;
    int unread;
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
                home.push(session.getChat(((MsgRow) row).f.name));
            }
        };
        list.rowH = 60;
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
        if (evt == Session.EVT_MSG || evt == Session.EVT_PRES || evt == Session.EVT_FL
                || evt == Session.EVT_FR || evt == Session.EVT_POKE || evt == Session.EVT_RECALL) {
            rebuild();
        }
    }

    private void rebuild() {
        data.removeAllElements();
        for (int i = 0; i < session.friends.size(); i++) {
            Friend f = (Friend) session.friends.elementAt(i);
            MsgRow r = new MsgRow();
            r.f = f;
            r.unread = f.unread;
            ChatScreen c = session.getChat(f.name);
            r.preview = c.getLastPreview();
            r.time = c.getLastTime();
            data.addElement(r);
        }
        for (int i = 0; i < data.size(); i++) {
            for (int j = i + 1; j < data.size(); j++) {
                MsgRow a = (MsgRow) data.elementAt(i);
                MsgRow b = (MsgRow) data.elementAt(j);
                if (key(a) < key(b)) {
                    data.setElementAt(b, i);
                    data.setElementAt(a, j);
                }
            }
        }
        list.clear();
        for (int i = 0; i < data.size(); i++) {
            list.add(data.elementAt(i));
        }
        list.emptyText = "还没有会话,去『好友』开始聊天";
        repaint();
    }

    private static long key(MsgRow r) {
        if (r.time > 0) {
            return r.time;
        }
        return r.unread > 0 ? 1 : 0;
    }

    private void paintMsgRow(Graphics g, Object rowObj, int ry, boolean selected) {
        MsgRow r = (MsgRow) rowObj;
        if (selected) {
            g.setColor(UI.C_SEL_BG);
            g.fillRoundRect(x + 4, ry + 3, width - 8, list.rowH - 6, 10, 10);
        }
        int d = 40;
        int ax = x + 12;
        int ay = ry + (list.rowH - d) / 2;
        int col = r.f.kind == 1 ? UI.C_QQ : UI.statusColor(r.f.status);
        AvatarView.draw(g, ax, ay, d, col, r.f.name, r.f.qq);
        int tx = ax + d + 10;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(r.f.name, 9), tx, ry + 10, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String pv = r.preview.length() == 0
                ? (r.f.kind == 1 ? "群聊" : "还没有消息") : r.preview;
        g.drawString(UI.cut(pv, 16), tx, ry + 31, Graphics.TOP | Graphics.LEFT);
        if (r.time > 0) {
            g.setColor(UI.C_DIM);
            g.drawString(UI.timeShort(r.time), x + width - 12, ry + 10,
                    Graphics.TOP | Graphics.RIGHT);
        }
        if (r.unread > 0) {
            UI.drawBadge(g, x + width - 12, ry + 28, r.unread);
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
        list.drag(py);
    }

    void pointerReleased(int px, int py) {
        list.release();
    }

    void onSoftKey() {
        session.sendReqFl();
        rebuild();
    }
}

// ==================== 好友 ====================

class FriendsTab extends Tab {

    private final Vector data = new Vector();
    private final RowList list;
    private int btnX, btnY, btnW, btnH;

    FriendsTab(HomeScreen h, Session s) {
        super(h, s);
        list = new RowList(this) {
            void paintRow(Graphics g, Object row, int idx, int ry, boolean selected) {
                paintFriendRow(g, row, ry, selected);
            }

            void tapRow(Object row) {
                home.push(session.getChat(((Friend) row).name));
            }
        };
        list.rowH = 56;
    }

    void setBounds(int x, int y, int w, int h) {
        super.setBounds(x, y, w, h);
        btnW = 96;
        btnH = 32;
        btnX = x + width - btnW;
        btnY = y;
        list.x = x;
        list.y = y + 42;
        list.width = width;
        list.height = height - 42;
    }

    void onShow() {
        rebuild();
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_FL || evt == Session.EVT_PRES) {
            rebuild();
        }
    }

    private void rebuild() {
        data.removeAllElements();
        for (int i = 0; i < session.friends.size(); i++) {
            data.addElement(session.friends.elementAt(i));
        }
        list.clear();
        for (int i = 0; i < data.size(); i++) {
            list.add(data.elementAt(i));
        }
        list.emptyText = "还没有好友,点右上角添加";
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
        AvatarView.draw(g, ax, ay, d, f.kind == 1 ? UI.C_QQ : UI.statusColor(f.status), f.name, f.qq);
        int tx = ax + d + 10;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(f.name, 10), tx, ry + 10, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString(f.kind == 1 ? "群聊" : Protocol.statusName(f.status), tx, ry + 31,
                Graphics.TOP | Graphics.LEFT);
        UI.drawChevron(g, x + width - 18, ry + list.rowH / 2 - 4, UI.C_OFF);
        g.setColor(UI.C_LINE);
        g.drawLine(tx, ry + list.rowH - 1, x + width - 12, ry + list.rowH - 1);
    }

    void paint(Graphics g) {
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String head = "好友 " + session.friends.size() + " 位";
        if (session.friends.size() == 0 && session.lastFlRaw.length() > 0) {
            head = "FL:" + UI.cut(session.lastFlRaw, 22);
        } else if (session.friends.size() == 0 && session.lastError.length() > 0) {
            head = "E:" + UI.cut(session.lastError, 22);
        }
        g.drawString(head, x + 4, y + 10, Graphics.TOP | Graphics.LEFT);
        UI.pill(g, btnX, btnY, btnW, btnH, "添加好友");
        list.paint(g, home.uiMgr().getWidth(), home.uiMgr().getHeight());
    }

    void pointerPressed(int px, int py) {
        if (px >= btnX && px <= btnX + btnW && py >= btnY && py <= btnY + btnH) {
            home.push(new AddFriendScreen());
            return;
        }
        list.pointerPressed(px, py);
    }

    void pointerDragged(int px, int py) {
        list.drag(py);
    }

    void pointerReleased(int px, int py) {
        list.release();
    }

    void onSoftKey() {
        session.sendReqFl();
        rebuild();
    }
}

// ==================== 动态 ====================

class MomentsTab extends Tab {

    private final RowList list;
    private final Field fPost = new Field("");
    private int pubX, pubY, refX;
    private static final int PUB_W = 76, BTN_H = 30, REF_W = 76;
    private boolean loading = false;

    MomentsTab(HomeScreen h, Session s) {
        super(h, s);
        list = new RowList(this) {
            void paintRow(Graphics g, Object row, int idx, int ry, boolean selected) {
                paintMomentRow(g, row, ry, selected);
            }

            void tapRow(Object row) {
                like((SpaceScreen.Post) row);
            }
        };
        list.rowH = 66;
        fPost.maxLen = 200;
        fPost.openNativeOnFire = false;
        fPost.onEnter = new Runnable() {
            public void run() {
                doPost();
            }
        };
    }

    void setBounds(int x, int y, int w, int h) {
        super.setBounds(x, y, w, h);
        pubX = x;
        pubY = y;
        refX = x + width - REF_W;
        list.x = x;
        list.y = y + 40;
        list.width = width;
        list.height = height - 40;
    }

    void onShow() {
        refresh();
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_FEED_BEGIN) {
            list.clear();
            loading = true;
            repaint();
        } else if (evt == Session.EVT_FEED) {
            Object[] o = (Object[]) data;
            SpaceScreen.Post p = new SpaceScreen.Post((String) o[0], ((Long) o[1]).longValue(),
                    (String) o[2], ((Long) o[3]).intValue());
            list.add(p);
            repaint();
        } else if (evt == Session.EVT_FEED_END) {
            loading = false;
            list.emptyText = "还没有说说,点『发布』来一条";
            repaint();
        } else if (evt == Session.EVT_SYS) {
            // 动态请求失败(如网关未就绪)时给出提示,避免一直"正在加载"
            if (loading) {
                loading = false;
                list.emptyText = (String) data;
                repaint();
            }
        }
    }

    private void refresh() {
        list.clear();
        loading = true;
        list.emptyText = "正在加载动态...";
        if (session.demoMode) {
            long t = System.currentTimeMillis() / 1000;
            list.add(new SpaceScreen.Post("小红", t - 600, "新买的手机壳到啦,手感很不错!", 1));
            list.add(new SpaceScreen.Post("小明", t - 3600, "今天天气真好,出来走走~", 5));
            list.add(new SpaceScreen.Post(session.user, t - 7200, "欢迎来到我的 QQ 空间!", 2));
            loading = false;
            list.emptyText = "还没有说说,点『发布』来一条";
        } else {
            session.sendFeed(null);
        }
        repaint();
    }

    private void paintMomentRow(Graphics g, Object rowObj, int ry, boolean selected) {
        SpaceScreen.Post p = (SpaceScreen.Post) rowObj;
        if (selected) {
            g.setColor(UI.C_SEL_BG);
            g.fillRoundRect(x + 4, ry + 3, width - 8, list.rowH - 6, 10, 10);
        }
        int d = 30;
        int ax = x + 12;
        int ay = ry + 10;
        Friend pf = session.getFriend(p.user);
        AvatarView.draw(g, ax, ay, d, UI.C_ACCENT, p.user, pf == null ? 0 : pf.qq);
        g.setFont(UI.F_SMALL_B);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(p.user, 10), ax + d + 8, ry + 12, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString(UI.timeShort(p.time), x + width - 12, ry + 12, Graphics.TOP | Graphics.RIGHT);
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(p.text, 18), ax + d + 8, ry + 30, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("赞 " + p.likes, ax + d + 8, ry + 51, Graphics.TOP | Graphics.LEFT);
        g.setColor(UI.C_LINE);
        g.drawLine(ax + d + 8, ry + list.rowH - 1, x + width - 12, ry + list.rowH - 1);
    }

    private void doPost() {
        String text = fPost.trimValue();
        if (text.length() == 0) {
            return;
        }
        fPost.clear();
        if (!session.demoMode) {
            session.sendPost(text);
        }
        list.addFirst(new SpaceScreen.Post(session.user, System.currentTimeMillis() / 1000, text, 0));
        list.emptyText = "还没有说说,点『发布』来一条";
        repaint();
    }

    private void like(SpaceScreen.Post p) {
        if (p.likedByMe) {
            return;
        }
        p.likedByMe = true;
        p.likes++;
        if (!session.demoMode) {
            session.sendLike(p.user, p.time);
        }
        repaint();
    }

    void paint(Graphics g) {
        UI.pillOutlined(g, pubX, pubY, PUB_W, BTN_H, "发布");
        UI.pillOutlined(g, refX, pubY, REF_W, BTN_H, "刷新");
        list.paint(g, home.uiMgr().getWidth(), home.uiMgr().getHeight());
    }

    void pointerPressed(int px, int py) {
        if (py >= pubY && py <= pubY + BTN_H) {
            if (px >= pubX && px <= pubX + PUB_W) {
                fPost.clear();
                home.uiMgr().getMidlet().openEditor("发布说说", "", 200, TextField.ANY, fPost);
                return;
            }
            if (px >= refX && px <= refX + REF_W) {
                refresh();
                return;
            }
        }
        list.pointerPressed(px, py);
    }

    void pointerDragged(int px, int py) {
        list.drag(py);
    }

    void pointerReleased(int px, int py) {
        list.release();
    }
}

// ==================== 搜索 ====================

class SearchItem {
    String name;
    int type; // 0=本地好友 1=远程用户(可加) 2=好友请求
    boolean online;

    SearchItem(String name, int type, boolean online) {
        this.name = name;
        this.type = type;
        this.online = online;
    }
}

class SearchTab extends Tab {

    private final Field fQuery = new Field("");
    private final RowList list;
    private int sBtnX, sBtnY, sBtnW, sBtnH;
    private int reqX, reqY, reqW, reqH;
    private String pendingRequest;

    SearchTab(HomeScreen h, Session s) {
        super(h, s);
        fQuery.showLabel = false;
        fQuery.maxLen = 16;
        fQuery.openNativeOnFire = false;
        fQuery.onEnter = new Runnable() {
            public void run() {
                doSearch();
            }
        };
        list = new RowList(this) {
            void paintRow(Graphics g, Object row, int idx, int ry, boolean selected) {
                paintItem(g, row, ry, selected);
            }

            void tapRow(Object row) {
                SearchItem it = (SearchItem) row;
                if (it.type == 3) {
                    return; // 分组标题不可点
                }
                if (it.type == 0) {
                    home.push(session.getChat(it.name));
                } else if (it.type == 1) {
                    session.sendAddFriend(it.name);
                } else {
                    pendingRequest = it.name;
                    home.tabMenu(SearchTab.this, new String[] { "接受", "拒绝" });
                }
            }
        };
        list.rowH = 54;
    }

    Field queryField() {
        return fQuery;
    }

    void setBounds(int x, int y, int w, int h) {
        super.setBounds(x, y, w, h);
        sBtnW = 84;
        sBtnH = 36;
        sBtnX = x + width - sBtnW;
        sBtnY = y;
        reqX = x;
        reqY = y;
        reqW = width - sBtnW - 8;
        reqH = 36;
        fQuery.x = x;
        fQuery.y = y;
        fQuery.width = width - sBtnW - 8;
        fQuery.height = 36;
        list.x = x;
        list.y = y + 46;
        list.width = width;
        list.height = height - 46;
    }

    void onShow() {
        rebuildRequests();
    }

    private void rebuildRequests() {
        list.clear();
        for (int i = 0; i < session.pendingRequests.size(); i++) {
            list.add(new SearchItem((String) session.pendingRequests.elementAt(i), 2, true));
        }
        list.emptyText = "输入账号搜索,或点『好友』开始聊天";
        if (list.size() > 0) {
            list.addFirst(new SearchItem("好友请求", 3, false));
            list.emptyText = "好友请求";
        }
        repaint();
    }

    private void doSearch() {
        String q = fQuery.trimValue();
        if (q.length() == 0) {
            home.alert("请输入要搜索的账号");
            return;
        }
        list.clear();
        home.setFocus(fQuery);
        if (session.demoMode) {
            for (int i = 0; i < session.friends.size(); i++) {
                Friend f = (Friend) session.friends.elementAt(i);
                if (f.name.indexOf(q) >= 0) {
                    list.add(new SearchItem(f.name, 0, f.status == Protocol.ST_ONLINE));
                }
            }
            list.emptyText = "没有匹配的好友";
        } else {
            list.emptyText = "正在搜索 " + q + " ...";
            session.sendSearch(q);
        }
        repaint();
    }

    private void paintItem(Graphics g, Object rowObj, int ry, boolean selected) {
        SearchItem it = (SearchItem) rowObj;
        if (selected) {
            g.setColor(UI.C_SEL_BG);
            g.fillRoundRect(x + 4, ry + 3, width - 8, list.rowH - 6, 10, 10);
        }
        if (it.type == 3) {
            g.setFont(UI.F_SMALL_B);
            g.setColor(UI.C_DIM);
            g.drawString(it.name, x + 14, ry + 18, Graphics.TOP | Graphics.LEFT);
            return;
        }
        int d = 32;
        int ax = x + 12;
        int ay = ry + (list.rowH - d) / 2;
        Friend lf = session.getFriend(it.name);
        long qq = lf == null ? 0 : lf.qq;
        if (it.type == 2) {
            AvatarView.draw(g, ax, ay, d, UI.C_AWAY, it.name, 0);
        } else {
            AvatarView.draw(g, ax, ay, d, UI.C_ACCENT, it.name, qq);
        }
        int tx = ax + d + 10;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(it.name, 10), tx, ry + 10, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        if (it.type == 0) {
            g.drawString(it.online ? "好友 · 在线" : "好友", tx, ry + 30, Graphics.TOP | Graphics.LEFT);
        } else if (it.type == 1) {
            g.drawString("发送好友请求", tx, ry + 30, Graphics.TOP | Graphics.LEFT);
        } else {
            g.drawString("点击处理", tx, ry + 30, Graphics.TOP | Graphics.LEFT);
        }
        UI.drawChevron(g, x + width - 18, ry + list.rowH / 2 - 4, UI.C_OFF);
        g.setColor(UI.C_LINE);
        g.drawLine(tx, ry + list.rowH - 1, x + width - 12, ry + list.rowH - 1);
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_SEARCH) {
            Object[] o = (Object[]) data;
            String name = (String) o[0];
            int found = ((Integer) o[1]).intValue();
            if (found == 1) {
                list.add(new SearchItem(name, 1, ((Integer) o[2]).intValue() == 1));
                list.emptyText = "";
            } else {
                home.alert("未找到用户 " + name);
            }
            repaint();
        } else if (evt == Session.EVT_FR) {
            rebuildRequests();
        } else if (evt == Session.EVT_SYS) {
            home.alert((String) data);
        }
    }

    void onMenuSelected(int index) {
        if (pendingRequest != null) {
            session.sendFrAck(pendingRequest, index == 0);
            session.pendingRequests.removeElement(pendingRequest);
            pendingRequest = null;
            rebuildRequests();
        }
    }

    void paint(Graphics g) {
        fQuery.paint(g);
        UI.pill(g, sBtnX, sBtnY, sBtnW, sBtnH, "搜索");
        list.paint(g, home.uiMgr().getWidth(), home.uiMgr().getHeight());
    }

    void pointerPressed(int px, int py) {
        if (px >= sBtnX && px <= sBtnX + sBtnW && py >= sBtnY && py <= sBtnY + sBtnH) {
            doSearch();
            return;
        }
        if (fQuery.pointerHit(px, py)) {
            home.setFocus(fQuery);
            home.uiMgr().getMidlet().openEditor("搜索账号", fQuery.getValue(), 16, TextField.ANY, fQuery);
            return;
        }
        list.pointerPressed(px, py);
    }

    void pointerDragged(int px, int py) {
        list.drag(py);
    }

    void pointerReleased(int px, int py) {
        list.release();
    }
}

// ==================== 我的 ====================

class MeTab extends Tab {

    private static final int ROW_H = 46;
    private final String[] rows = { "我的资料", "我的空间", "设置", "关于", "诊断", "退出登录" };
    private int scrollPx = 0;
    private int pressY = -1;
    private int pressScroll = 0;
    private boolean dragged = false;
    private long regTime = 0;
    private int friendCount = -1;

    MeTab(HomeScreen h, Session s) {
        super(h, s);
    }

    void onShow() {
        friendCount = session.friends.size();
        if (session.demoMode) {
            regTime = System.currentTimeMillis() / 1000 - 30L * 24 * 3600;
        } else {
            session.sendProf(session.user);
        }
        scrollPx = 0;
    }

    void onEvent(int evt, Object data) {
        if (evt == Session.EVT_PROF) {
            Object[] o = (Object[]) data;
            String name = (String) o[0];
            if (name.equals(session.user)) {
                friendCount = ((Integer) o[2]).intValue();
                regTime = ((Long) o[3]).longValue();
                repaint();
            }
        }
    }

    private int contentHeight() {
        return 4 + 104 + 12 + rows.length * ROW_H + 8;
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
        // 资料卡
        UI.card(g, x, cardTop, width, 104);
        AvatarView.draw(g, x + 16, cardTop + 24, 56, UI.C_ACCENT, session.user, session.qq);
        g.setFont(UI.F_LARGE);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(session.user == null ? "" : session.user, 8), x + 86, cardTop + 26,
                Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString(Protocol.statusName(session.status)
                + (friendCount >= 0 ? " · " + friendCount + " 位好友" : ""),
                x + 86, cardTop + 52, Graphics.TOP | Graphics.LEFT);
        if (regTime > 0) {
            g.setColor(UI.C_DIM);
            g.drawString("注册于 " + UI.dateText(regTime), x + 86, cardTop + 70,
                    Graphics.TOP | Graphics.LEFT);
        }
        // 功能行
        int listTop = cardTop + 104 + 12;
        UI.card(g, x, listTop, width, rows.length * ROW_H);
        g.clipRect(x + 1, y, width - 2, height);
        for (int i = 0; i < rows.length; i++) {
            int ry = listTop + i * ROW_H;
            if (ry > y + height) {
                break;
            }
            if (ry + ROW_H < y) {
                continue;
            }
            g.setFont(UI.F_MED);
            g.setColor(i == rows.length - 1 ? UI.C_RED : UI.C_TEXT);
            g.drawString(rows[i], x + 16, ry + (ROW_H - UI.F_MED.getHeight()) / 2,
                    Graphics.TOP | Graphics.LEFT);
            if (i < rows.length - 1) {
                UI.drawChevron(g, x + width - 20, ry + ROW_H / 2 - 4, UI.C_OFF);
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
        if (px < x || px > x + width) {
            return;
        }
        int cardTop = y + 4 - scrollPx;
        int listTop = cardTop + 104 + 12;
        int idx = (py - listTop) / ROW_H;
        if (py >= listTop && idx >= 0 && idx < rows.length) {
            // 记录待点按的行,松手时执行(拖动则取消)
            pendingRow = idx;
        } else {
            pendingRow = -1;
        }
    }

    private int pendingRow = -1;

    void pointerDragged(int px, int py) {
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -4 || d > 4) {
            dragged = true;
            pendingRow = -1;
        }
        int contentH = contentHeight();
        int maxScroll = contentH - height;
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
            home.push(new ProfileScreen(null));
        } else if (idx == 1) {
            home.push(new SpaceScreen(null));
        } else if (idx == 2) {
            home.push(new SettingsScreen());
        } else if (idx == 3) {
            home.alert("J2QQ 即时通讯 v" + home.uiMgr().getMidlet().getVersion()
                    + "\nJ2ME 自绘触屏界面\nMIDP 2.0 / CLDC 1.1\n仅供学习交流使用");
        } else if (idx == 4) {
            // 诊断:把协议层真实状态摊开看
            home.alert("好友数: " + session.friends.size()
                    + "\nQQ: " + session.qq
                    + "\n事件序列: " + (session.debugTrace.length() == 0 ? "-" : session.debugTrace)
                    + "\n末行: " + (session.lastLine.length() == 0 ? "-" : session.lastLine)
                    + "\n异常: " + (session.lastError.length() == 0 ? "-" : session.lastError));
        } else {
            home.showLogoutConfirm();
        }
        repaint();
    }
}
