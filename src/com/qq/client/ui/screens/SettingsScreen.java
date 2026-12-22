package com.qq.client.ui.screens;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.Settings;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 设置:连接状态 / 上游地址 / 重连 / 刷新联系人 / 关于 / 退出 */
public class SettingsScreen extends Screen {

    private static final String[] ROWS = {
            "连接状态", "上游地址", "重新连接", "刷新联系人", "后台保持连接",
            "消息提示音", "提示音音量", "关于 J2QQ", "退出登录"
    };
    private static final int ROW_KEEPALIVE = 4;
    private static final int ROW_NOTIFY = 5;
    private static final int ROW_VOLUME = 6;
    private static final int ROW_ABOUT = 7;
    private static final int ROW_LOGOUT = 8;

    private int rowTop;
    private int rowH = 50;
    private int menuMode = 0;
    private int pressIndex = -1;
    private int pressY = -1;
    private boolean sliderDragging;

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

    private String statusText() {
        if (session.demoMode) {
            return "演示模式";
        }
        if (session.isConnecting()) {
            return "正在连接";
        }
        if (session.connected()) {
            return session.qq > 0 ? Long.toString(session.qq) : "已连接";
        }
        return "未连接";
    }

    public void paint(Graphics g) {
        paintTitle(g);
        UI.card(g, 8, rowTop, w - 16, ROWS.length * rowH);
        for (int i = 0; i < ROWS.length; i++) {
            int ry = rowTop + i * rowH;
            g.setFont(UI.F_MED);
            g.setColor(i == ROW_LOGOUT ? UI.C_RED : UI.C_TEXT);
            g.drawString(ROWS[i], 24, ry + (rowH - UI.F_MED.getHeight()) / 2,
                    Graphics.TOP | Graphics.LEFT);
            String right = null;
            if (i == 0) {
                right = statusText();
            } else if (i == 1) {
                right = UI.cut(Settings.upstreamUrl.length() == 0
                        ? "(未设置)" : Settings.upstreamUrl, 18);
            } else if (i == ROW_KEEPALIVE) {
                right = Settings.keepAlive ? "开" : "关";
            } else if (i == ROW_NOTIFY) {
                right = Settings.notifySound ? "开" : "关";
            }
            if (right != null) {
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_DIM);
                g.drawString(right, w - 30, ry + (rowH - UI.F_SMALL.getHeight()) / 2,
                        Graphics.TOP | Graphics.RIGHT);
            }
            if (i == ROW_VOLUME) {
                paintVolumeSlider(g, ry);
            }
            if (i < ROWS.length - 1) {
                if (hasChevron(i)) {
                    UI.drawChevron(g, w - 22, ry + rowH / 2 - 4, UI.C_OFF);
                }
                g.setColor(UI.C_LINE);
                g.drawLine(24, ry + rowH - 1, w - 20, ry + rowH - 1);
            }
        }
        UI.drawSoftbar(g, w, h, "重连", "返回");
    }

    private boolean hasChevron(int index) {
        return index != ROW_NOTIFY && index != ROW_VOLUME;
    }

    private int volumeTrackX() {
        return 148;
    }

    private int volumeTrackW() {
        int tw = w - volumeTrackX() - 52;
        return tw < 40 ? 40 : tw;
    }

    private void paintVolumeSlider(Graphics g, int ry) {
        int tx = volumeTrackX();
        int tw = volumeTrackW();
        int cy = ry + rowH / 2;
        int volume = Settings.notifyVolume;
        if (volume < 0) {
            volume = 0;
        } else if (volume > 100) {
            volume = 100;
        }
        int fill = volume * tw / 100;
        g.setColor(UI.C_LINE);
        g.fillRoundRect(tx, cy - 2, tw, 4, 4, 4);
        if (fill > 0) {
            g.setColor(UI.C_ACCENT);
            g.fillRoundRect(tx, cy - 2, fill, 4, 4, 4);
        }
        g.setColor(UI.C_ACCENT);
        g.fillRoundRect(tx + fill - 6, cy - 6, 12, 12, 12, 12);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString(volume + "%", w - 30,
                cy - UI.F_SMALL.getHeight() / 2, Graphics.TOP | Graphics.RIGHT);
    }

    private void updateVolumeFromX(int px) {
        int tx = volumeTrackX();
        int tw = volumeTrackW();
        int v = (px - tx) * 100 / tw;
        if (v < 0) {
            v = 0;
        } else if (v > 100) {
            v = 100;
        }
        if (v != Settings.notifyVolume) {
            Settings.notifyVolume = v;
            repaint();
        }
    }

    public void onSoft1() {
        reconnect();
    }

    private void reconnect() {
        if (Settings.upstreamUrl.length() == 0) {
            ui.alert("还没设置上游地址");
            ui.push(new ConnectScreen());
            return;
        }
        session.connect(Settings.upstreamUrl, Settings.token);
        ui.alert("正在重连…");
    }

    public void pointerPressed(int px, int py) {
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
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
        sliderDragging = false;
        if (py >= rowTop && py <= rowTop + ROWS.length * rowH
                && px >= 8 && px <= w - 8) {
            int idx = (py - rowTop) / rowH;
            if (idx == ROW_VOLUME) {
                int tx = volumeTrackX();
                if (px >= tx - 12 && px <= tx + volumeTrackW() + 12) {
                    sliderDragging = true;
                    updateVolumeFromX(px);
                }
                return;
            }
            pressIndex = idx;
        }
    }

    public void onAlert() {
        if (sliderDragging) {
            Settings.save();
        }
        sliderDragging = false;
        pressIndex = -1;
        pressY = -1;
    }

    public void pointerDragged(int px, int py) {
        if (sliderDragging) {
            updateVolumeFromX(px);
            return;
        }
        super.pointerDragged(px, py);
    }

    public void pointerReleased(int px, int py) {
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        if (sliderDragging) {
            updateVolumeFromX(px);
            sliderDragging = false;
            Settings.save();
            repaint();
            pressIndex = -1;
            return;
        }
        if (pressIndex >= 0 && Math.abs(py - pressY) < 6) {
            activate(pressIndex);
        }
        pressIndex = -1;
    }

    private void activate(int idx) {
        if (idx == 0) {
            ui.alert("连接状态:" + statusText()
                    + "\n上游:" + Settings.upstreamUrl
                    + "\n版本:" + (session.versionInfo.length() == 0
                            ? "未知" : session.versionInfo)
                    + "\n重连次数:" + session.reconnectCount());
        } else if (idx == 1) {
            ui.push(new ConnectScreen());
        } else if (idx == 2) {
            reconnect();
        } else if (idx == 3) {
            session.refreshAll();
            ui.alert("已请求刷新好友与群列表");
        } else if (idx == ROW_KEEPALIVE) {
            Settings.keepAlive = !Settings.keepAlive;
            Settings.save();
            ui.alert(Settings.keepAlive
                    ? "挂起时保持连接\n(可能耗电/被系统杀掉)"
                    : "挂起时断开连接\n(后台收不到消息)");
        } else if (idx == ROW_NOTIFY) {
            Settings.notifySound = !Settings.notifySound;
            Settings.save();
            repaint();
            ui.alert(Settings.notifySound
                    ? "消息提示音已开启\n拖动下方音量条调整音量"
                    : "消息提示音已关闭");
        } else if (idx == ROW_VOLUME) {
            // 音量行由 pointerPressed/pointerDragged 的滑条处理
        } else if (idx == ROW_ABOUT) {
            ui.alert("J2QQ v" + ui.getMidlet().getVersion()
                    + "\nJ2ME 客户端 / OneBot 11 应用端"
                    + "\nMIDP 2.0 · CLDC 1.1"
                    + "\n仅供学习交流使用");
        } else if (idx == ROW_LOGOUT) {
            menuMode = 2;
            openMenu(new String[] { "断开并回到连接页", "取消" });
        }
    }

    protected void menuSelected(int index, String label) {
        if (menuMode == 2 && index == 0) {
            session.reset();
            ui.reset(new ConnectScreen());
        }
        repaint();
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_OPEN || evt == Session.EVT_BYE
                || evt == Session.EVT_LOGIN_OK || evt == Session.EVT_STATUS
                || evt == Session.EVT_CONNECTING) {
            repaint();
        }
    }
}
