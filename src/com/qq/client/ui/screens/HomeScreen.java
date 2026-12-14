package com.qq.client.ui.screens;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Graphics;

import com.qq.client.Friend;
import com.qq.client.Session;
import com.qq.client.net.Protocol;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 主壳层(触屏版):
 * 顶部标题栏显示当前页名,底部五个长条标签按钮(消息/好友/动态/搜索/我的)。
 * 原来的主菜单功能分别归入各标签与「我的 → 设置」。
 */
public class HomeScreen extends Screen {

    static final String[] TAB_NAMES = { "消息", "好友", "动态", "搜索", "我的" };

    private final Tab[] tabs = new Tab[5];
    private int tabIndex = 0;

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
        tabs[2] = new MomentsTab(this, session);
        tabs[3] = new SearchTab(this, session);
        tabs[4] = new MeTab(this, session);
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBounds(8, top, w - 16, bottom - top);
        }
        add(((SearchTab) tabs[3]).queryField());
        tabs[0].onShow();
    }

    /** 好友列表为空时的自愈重试(最多 5 次,每次隔 3 秒) */
    private Thread healThread;

    public void onShow() {
        if (tabs[tabIndex] != null) {
            tabs[tabIndex].onShow();
        }
        if (session.friends.size() == 0 && !session.demoMode) {
            startHeal();
        }
        repaint();
    }

    private void startHeal() {
        if (healThread != null) {
            return;
        }
        healThread = new Thread(new Runnable() {
            public void run() {
                for (int i = 0; i < 5; i++) {
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (session.friends.size() > 0) {
                        return;
                    }
                    session.sendReqFl();
                }
            }
        });
        healThread.start();
    }

    // ---------------- 标签切换 ----------------

    public void setTab(int i) {
        if (i < 0 || i >= tabs.length || i == tabIndex) {
            return;
        }
        tabs[tabIndex].onHide();
        tabIndex = i;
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

    /** 由标签页发起的弹出菜单,选择结果回调到该标签页 */
    private Tab menuOwner;

    public void tabMenu(Tab owner, String[] labels) {
        menuOwner = owner;
        openMenu(labels);
    }

    public void showLogoutConfirm() {
        menuOwner = null;
        openMenu(new String[] { "退出登录", "取消" });
    }

    // ---------------- 绘制 ----------------

    public void paint(Graphics g) {
        UI.drawHeader(g, w, TAB_NAMES[tabIndex], ui.canGoBack(), statusLine());
        tabs[tabIndex].paint(g);
        paintNav(g);
    }

    private String statusLine() {
        return Protocol.statusName(session.status) + " · " + session.friends.size() + " 个会话";
    }

    private void paintNav(Graphics g) {
        int top = h - UI.NAV_H;
        g.setColor(UI.C_NAV);
        g.fillRect(0, top, w, UI.NAV_H);
        g.setColor(UI.C_LINE);
        g.drawLine(0, top, w - 1, top);
        int cw = w / 5;
        int unread = totalUnread();
        for (int i = 0; i < 5; i++) {
            int cx = i * cw + cw / 2;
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
        }
    }

    public int totalUnread() {
        int n = 0;
        for (int i = 0; i < session.friends.size(); i++) {
            n += ((Friend) session.friends.elementAt(i)).unread;
        }
        return n;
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
            tabs[tabIndex].onSoftKey();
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
            int i = px * 5 / w;
            if (i > 4) {
                i = 4;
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
        if (menuOwner != null) {
            Tab t = menuOwner;
            menuOwner = null;
            t.onMenuSelected(index);
            return;
        }
        if (index == 0) {
            session.logout();
        }
    }

    public void onEvent(int evt, Object data) {
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] != null) {
                tabs[i].onEvent(evt, data);
            }
        }
        if (evt == Session.EVT_MSG || evt == Session.EVT_PRES || evt == Session.EVT_FL) {
            repaint();
        }
    }
}
