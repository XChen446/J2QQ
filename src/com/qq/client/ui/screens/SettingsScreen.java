package com.qq.client.ui.screens;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.Settings;
import com.qq.client.net.Protocol;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 设置:状态切换 / 刷新好友列表 / 服务器信息 / 关于 / 退出登录 */
public class SettingsScreen extends Screen {

    private static final String[] ROWS = {
            "我的状态", "刷新好友列表", "服务器地址", "关于 J2QQ", "退出登录"
    };

    private int rowTop;
    private int rowH = 50;
    private int menuMode = 0;
    private int pressIndex = -1;
    private int pressY = -1;

    public SettingsScreen() {
        title = "设置";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        rowTop = UI.TITLE_H + 12;
        rowH = Math.min(52, (h - UI.TITLE_H - 12 - 40) / ROWS.length);
        if (rowH < 36) {
            rowH = 36;
        }
    }

    public void paint(Graphics g) {
        paintTitle(g);
        UI.card(g, 8, rowTop, w - 16, ROWS.length * rowH);
        for (int i = 0; i < ROWS.length; i++) {
            int ry = rowTop + i * rowH;
            g.setFont(UI.F_MED);
            g.setColor(i == ROWS.length - 1 ? UI.C_RED : UI.C_TEXT);
            g.drawString(ROWS[i], 24, ry + (rowH - UI.F_MED.getHeight()) / 2,
                    Graphics.TOP | Graphics.LEFT);
            String right = null;
            if (i == 0) {
                right = Protocol.statusName(session.status);
            } else if (i == 2) {
                right = Settings.server + ":" + Settings.port;
            }
            if (right != null) {
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_DIM);
                g.drawString(right, w - 30, ry + (rowH - UI.F_SMALL.getHeight()) / 2,
                        Graphics.TOP | Graphics.RIGHT);
            }
            if (i < ROWS.length - 1) {
                UI.drawChevron(g, w - 22, ry + rowH / 2 - 4, UI.C_OFF);
                g.setColor(UI.C_LINE);
                g.drawLine(24, ry + rowH - 1, w - 20, ry + rowH - 1);
            }
        }
        UI.drawSoftbar(g, w, h, "刷新", "返回");
    }

    public void onSoft1() {
        session.sendReqFl();
        ui.alert("已请求刷新好友列表");
    }

    public void pointerPressed(int px, int py) {
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        // 标题栏返回箭头 / 底部软键条:交给基类或直接返回
        if (py < UI.TITLE_H) {
            if (px < 34) {
                ui.back();
            }
            return;
        }
        if (py >= h - 24) {
            ui.back();
            return;
        }
        pressY = py;
        pressIndex = -1;
        if (py >= rowTop && py <= rowTop + ROWS.length * rowH
                && px >= 8 && px <= w - 8) {
            pressIndex = (py - rowTop) / rowH;
        }
    }

    public void pointerReleased(int px, int py) {
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        if (pressIndex >= 0 && Math.abs(py - pressY) < 6) {
            activate(pressIndex);
        }
        pressIndex = -1;
    }

    private void activate(int idx) {
        if (idx == 0) {
            menuMode = 1;
            openMenu(new String[] {
                    (session.status == Protocol.ST_ONLINE ? "> " : "") + "在线",
                    (session.status == Protocol.ST_BUSY ? "> " : "") + "忙碌",
                    (session.status == Protocol.ST_AWAY ? "> " : "") + "离开" });
        } else if (idx == 1) {
            session.sendReqFl();
            ui.alert("已请求刷新好友列表");
        } else if (idx == 2) {
            ui.alert("当前服务器\n" + Settings.server + ":" + Settings.port);
        } else if (idx == 3) {
            ui.alert("J2QQ 即时通讯 v" + ui.getMidlet().getVersion()
                    + "\nJ2ME 自绘触屏界面\nMIDP 2.0 / CLDC 1.1\n仅供学习交流使用");
        } else {
            menuMode = 2;
            openMenu(new String[] { "确定退出登录", "取消" });
        }
    }

    protected void menuSelected(int index, String label) {
        if (menuMode == 1) {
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
        repaint();
    }
}
