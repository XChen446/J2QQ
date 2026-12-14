package com.qq.client.ui.screens;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Friend;
import com.qq.client.Session;
import com.qq.client.net.Protocol;
import com.qq.client.ui.Button;
import com.qq.client.ui.ListView;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 主界面:我的状态 + 好友列表(状态点、未读角标)+ 菜单 */
public class MainScreen extends Screen {

    private final ListView list = new ListView();
    private final Button btnMenu = new Button("菜 单");
    private final Button btnChat = new Button("打开聊天");
    private int menuMode = 0; // 0 主菜单 / 1 状态菜单 / 2 退出确认

    public MainScreen() {
        title = "J2QQ";
        btnChat.primary = false;
        btnMenu.action = new Runnable() {
            public void run() {
                menuMode = 0;
                openMainMenu();
            }
        };
        btnChat.action = new Runnable() {
            public void run() {
                openChat();
            }
        };
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        list.x = 8;
        list.y = 64;
        list.width = w - 16;
        list.height = h - 64 - 60;
        list.setRowHeight(38);
        list.onSelect = new Runnable() {
            public void run() {
                openChat();
            }
        };
        btnMenu.x = 8; btnMenu.y = h - 56;
        btnMenu.width = (w - 26) / 2; btnMenu.height = 34;
        btnChat.x = w / 2 + 5; btnChat.y = h - 56;
        btnChat.width = (w - 26) / 2; btnChat.height = 34;
        add(list);
        add(btnMenu);
        add(btnChat);
        setFocus(list);
    }

    public void onShow() {
        refreshList();
        repaint();
    }

    private void refreshList() {
        list.clear();
        for (int i = 0; i < session.friends.size(); i++) {
            Friend f = (Friend) session.friends.elementAt(i);
            String sub;
            int dot;
            if (f.kind == 1) { // 群
                dot = UI.C_QQ;
                sub = "群聊" + (f.unread > 0 ? " · " + f.unread + " 条新消息" : "");
            } else {
                dot = UI.statusColor(f.status);
                sub = Protocol.statusName(f.status)
                        + (f.unread > 0 ? " · " + f.unread + " 条新消息" : "");
            }
            list.addItem(f.name, sub, dot, f.unread, f);
        }
        list.emptyText = "暂无会话";
    }

    private void openChat() {
        ListView.Item it = list.getSelected();
        if (it == null) {
            ui.alert("请先选择一个好友");
            return;
        }
        ui.push(session.getChat(it.text));
    }

    public void paint(Graphics g) {
        paintTitle(g);
        // 我的信息条
        UI.drawPenguin(g, 8, 30, 20);
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(session.user == null ? "" : session.user, 36, 31, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("状态: " + Protocol.statusName(session.status) + "  好友 " + session.friends.size() + " 人",
                36, 31 + UI.F_MED.getHeight(), Graphics.TOP | Graphics.LEFT);
        g.setColor(UI.statusColor(session.status));
        g.fillArc(w - 20, 38, 10, 10, 0, 360);
        list.paint(g);
        btnMenu.paint(g);
        btnChat.paint(g);
        paintSoftbar(g, "菜单", "退出");
    }

    public void onSoft1() {
        menuMode = 0;
        openMainMenu();
    }

    public boolean onBack() {
        menuMode = 2;
        openMenu(new String[] { "确定退出登录", "取消" });
        return true;
    }

    private void openMainMenu() {
        openMenu(new String[] { "添加好友", "我的资料", "我的空间", "切换状态", "刷新好友列表", "关于", "退出登录" });
    }

    private void openStatusMenu() {
        openMenu(new String[] {
                (session.status == Protocol.ST_ONLINE ? "> " : "") + "在线",
                (session.status == Protocol.ST_BUSY ? "> " : "") + "忙碌",
                (session.status == Protocol.ST_AWAY ? "> " : "") + "离开" });
    }

    protected void menuSelected(int index, String label) {
        if (menuMode == 0) {
            if (index == 0) {
                ui.push(new AddFriendScreen());
            } else if (index == 1) {
                ui.push(new ProfileScreen(null));
            } else if (index == 2) {
                ui.push(new SpaceScreen(null));
            } else if (index == 3) {
                menuMode = 1;
                openStatusMenu();
            } else if (index == 4) {
                session.sendReqFl();
            } else if (index == 5) {
                ui.alert("J2QQ 即时通讯 v" + ui.getMidlet().getVersion()
                        + "\nJ2ME 自绘界面演示\n客户端: MIDP 2.0 / CLDC 1.1\n服务端: Java SE\n仅供学习交流使用");
            } else if (index == 6) {
                menuMode = 2;
                openMenu(new String[] { "确定退出登录", "取消" });
            }
        } else if (menuMode == 1) {
            if (index == 0) {
                session.setStatus(Protocol.ST_ONLINE);
            } else if (index == 1) {
                session.setStatus(Protocol.ST_BUSY);
            } else if (index == 2) {
                session.setStatus(Protocol.ST_AWAY);
            }
        } else if (menuMode == 2) {
            if (index == 0) {
                session.logout();
            }
        }
    }

    public void pointerPressed(int px, int py) {
        // 点按状态圆点快速切换状态
        if (px >= w - 26 && px <= w - 8 && py >= 30 && py <= 54) {
            menuMode = 1;
            openStatusMenu();
            return;
        }
        super.pointerPressed(px, py);
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_FL || evt == Session.EVT_PRES) {
            refreshList();
            repaint();
        } else if (evt == Session.EVT_FR) {
            ui.alert((String) data + " 请求添加你为好友\n请在『添加好友』界面处理");
        } else if (evt == Session.EVT_SYS) {
            ui.alert((String) data);
        }
    }
}
