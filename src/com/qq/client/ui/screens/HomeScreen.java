package com.qq.client.ui.screens;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.UpdateCheck;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 主壳层:顶部标题栏,底部五个标签(消息 / 好友 / 群 / 空间 / 我的)。
 *
 * 相比旧版少了"动态"和"搜索"两页 —— 那两个页面的数据源是私有行协议里的
 * FEED/SEARCH 命令,OneBot 11 没有对应能力,留着只能是一具空壳。
 * 多出来的"群"页是新增的:旧版把群硬塞进好友列表(kind=1),
 * 而 OneBot 有独立的 get_group_list,群本来就该单独一栏。
 */
public class HomeScreen extends Screen {

    static final String[] TAB_NAMES = { "消息", "好友", "群", "空间", "我的" };

    private final Tab[] tabs = new Tab[5];
    private int tabIndex = 0;
    /** 非 null 时表示当前弹出的是会话长按菜单,值为会话 key */
    private String convMenuKey;

    public HomeScreen() {
        title = "消息";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        int top = UI.TITLE_H + 4;
        int bottom = h - UI.NAV_H - 4;
        tabs[0] = new MsgTab(this, session);
        tabs[1] = new FriendsTab(this, session);
        tabs[2] = new GroupsTab(this, session);
        tabs[3] = new SpaceTab(this, session);
        tabs[4] = new MeTab(this, session);
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBounds(8, top, w - 16, bottom - top);
        }
        tabs[0].onShow();
    }

    public void onShow() {
        if (tabs[tabIndex] != null) {
            tabs[tabIndex].onShow();
        }
        repaint();
    }

    // ---------------- 标签切换 ----------------

    public void setTab(int i) {
        if (i < 0 || i >= tabs.length || i == tabIndex || tabs[i] == null) {
            return;
        }
        tabs[tabIndex].onHide();
        tabIndex = i;
        title = TAB_NAMES[i];
        tabs[i].onShow();
        repaint();
    }

    public int getTabIndex() {
        return tabIndex;
    }

    public void switchTab(int delta) {
        int n = tabs.length;
        setTab(((tabIndex + delta) % n + n) % n);
    }

    public UIManager uiMgr() {
        return ui;
    }

    public void push(Screen s) {
        ui.push(s);
    }

    public void alert(String text) {
        ui.alert(text);
    }

    /** 消息列表长按:置顶 / 免打扰菜单。 */
    void showConversationMenu(String key, boolean pinned, boolean muted) {
        convMenuKey = key;
        openMenu(new String[] {
                pinned ? "取消置顶" : "置顶聊天",
                muted ? "取消免打扰" : "消息免打扰",
                "取消"
        });
    }

    public void showLogoutConfirm() {
        convMenuKey = null;
        openMenu(new String[] { "断开并回到设置页", "取消" });
    }

    protected void closePopup() {
        convMenuKey = null;
        super.closePopup();
    }

    // ---------------- 绘制 ----------------

    public void paint(Graphics g) {
        UI.drawHeader(g, w, TAB_NAMES[tabIndex], ui.canGoBack(), statusLine());
        tabs[tabIndex].paint(g);
        paintNav(g);
    }

    /** 标题栏右侧的状态串:一眼能看出"连没连上、连的是谁" */
    private String statusLine() {
        if (session.demoMode) {
            return "演示模式";
        }
        if (session.isConnecting()) {
            return "正在连接…";
        }
        if (session.connected()) {
            String who = session.user == null ? "" : session.user;
            if (who.length() == 0) {
                who = session.qq > 0 ? Long.toString(session.qq) : "已连接";
            }
            return who;
        }
        return "未连接";
    }

    private void paintNav(Graphics g) {
        int top = h - UI.NAV_H;
        g.setColor(UI.C_NAV);
        g.fillRect(0, top, w, UI.NAV_H);
        g.setColor(UI.C_LINE);
        g.drawLine(0, top, w - 1, top);
        int unread = session.totalUnread();
        for (int i = 0; i < TAB_NAMES.length; i++) {
            int left = i * w / TAB_NAMES.length;
            int right = (i + 1) * w / TAB_NAMES.length;
            int cx = (left + right) / 2;
            boolean sel = i == tabIndex;
            int color = sel ? UI.C_ACCENT : UI.C_DIM;
            if (sel) {
                g.setColor(UI.C_ACCENT);
                g.fillRoundRect(cx - 14, top + 2, 28, 3, 2, 2);
            }
            UI.drawNavIcon(g, i, cx, top + 18, color);
            g.setFont(UI.F_SMALL);
            g.setColor(color);
            g.drawString(TAB_NAMES[i], cx, top + 31, Graphics.TOP | Graphics.HCENTER);
            if (i == 0 && unread > 0) {
                UI.drawBadge(g, cx + 18, top + 5, unread);
            }
            if (i == 4 && UpdateCheck.hasUpdate()) {
                // 新版本:只点个红点,不弹窗、不打断
                g.setColor(UI.C_RED);
                g.fillArc(cx + 12, top + 6, 8, 8, 0, 360);
            }
        }
    }

    // ---------------- 事件 ----------------

    public void keyPressed(int keyCode) {
        if (hasPopup()) {
            super.keyPressed(keyCode);
            return;
        }
        if (keyCode == -7) {
            if (!onBack()) {
                ui.back();
            }
            return;
        }
        if (keyCode == -6) {
            onSoft1();
            return;
        }
        int ga = ui.getGameAction(keyCode);
        if (ga == Canvas.LEFT) {
            switchTab(-1);
            return;
        }
        if (ga == Canvas.RIGHT) {
            switchTab(1);
            return;
        }
        tabs[tabIndex].keyPressed(keyCode);
    }

    public void pointerPressed(int px, int py) {
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        if (py >= h - UI.NAV_H) {
            int i = 0;
            for (int k = 0; k < TAB_NAMES.length; k++) {
                int left = k * w / TAB_NAMES.length;
                int right = (k + 1) * w / TAB_NAMES.length;
                if (px >= left && px < right) {
                    i = k;
                    break;
                }
            }
            setTab(i);
            return;
        }
        if (py <= UI.TITLE_H) {
            if (ui.canGoBack() && px < 34) {
                ui.back();
            }
            return;
        }
        tabs[tabIndex].pointerPressed(px, py);
    }

    public void pointerDragged(int px, int py) {
        if (hasPopup()) {
            super.pointerDragged(px, py);
            return;
        }
        if (py < h - UI.NAV_H) {
            tabs[tabIndex].pointerDragged(px, py);
        }
    }

    public void pointerReleased(int px, int py) {
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        tabs[tabIndex].pointerReleased(px, py);
    }

    public void onSoft1() {
        tabs[tabIndex].onSoftKey();
    }

    public boolean onBack() {
        showLogoutConfirm();
        return true;
    }

    protected void menuSelected(int index, String label) {
        if (convMenuKey != null) {
            String key = convMenuKey;
            convMenuKey = null;
            if (index == 0) {
                session.setPinned(key, !session.isPinned(key));
                ((MsgTab) tabs[0]).onPinChanged();
            } else if (index == 1) {
                session.setMuted(key, !session.isMuted(key));
                tabs[0].onShow();
            }
            repaint();
            return;
        }
        if (index == 0) {
            session.disconnect();
            ui.reset(new ConnectScreen());
        }
    }

    public void onEvent(int evt, Object data) {
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] != null) {
                tabs[i].onEvent(evt, data);
            }
        }
        if (evt == Session.EVT_MSG || evt == Session.EVT_FL || evt == Session.EVT_GL
                || evt == Session.EVT_STATUS || evt == Session.EVT_OPEN
                || evt == Session.EVT_BYE || evt == Session.EVT_CONNECTING
                || evt == Session.EVT_UPDATE) {
            repaint();
        }
    }
}
