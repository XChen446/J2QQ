package com.qq.client;

import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.TextBox;
import javax.microedition.midlet.MIDlet;

import com.qq.client.ui.UIManager;
import com.qq.client.ui.screens.ConnectScreen;
import com.qq.client.ui.screens.HomeScreen;

/**
 * 入口(MIDlet)。整个界面是一个自绘的全屏 Canvas(UIManager),各界面为 Screen。
 *
 * 启动决策:
 *   - MANIFEST 里有 J2QQ-Demo: true  -> 离线演示数据,不连网络
 *   - 有上游地址(MANIFEST 的 J2QQ-OneBot 或上次保存的) -> 直接进主界面并连接
 *   - 都没有 -> 连接页,让用户填 ws:// 地址
 *
 * 没有"登录"这一步:用户的 QQ 登录发生在协议端一侧,客户端只连 OneBot。
 */
public class QQMidlet extends MIDlet implements CommandListener {

    private Display display;
    private Session session;
    private UIManager ui;
    private Command cmdOk;
    private TextBox editor; // 原生文本编辑器(带键盘手机输入用)
    /** pauseApp 里因为设置而断开了,resume 时要重连 */
    private boolean pausedDisconnect;

    public void startApp() {
        if (ui != null) {
            if (session != null) {
                session.setForeground(true);
            }
            if (pausedDisconnect && session != null && !session.demoMode
                    && Settings.upstreamUrl.length() > 0) {
                session.connect(Settings.upstreamUrl, Settings.token);
            }
            pausedDisconnect = false;
            // 不覆盖 AMS 恢复的当前 Screen(可能停在 TextBox/聊天页)
            return;
        }
        display = Display.getDisplay(this);
        session = new Session(this);
        session.setForeground(true);
        ui = new UIManager(display, session);
        cmdOk = new Command("确定", Command.OK, 1);
        Settings.load();
        applyUpstreamProperty();
        session.prepareCache(Settings.upstreamUrl);

        if (isDemo()) {
            session.seedDemo();
            ui.reset(new HomeScreen());
        } else if (Settings.upstreamUrl.length() > 0) {
            ui.reset(new HomeScreen());
            session.connect(Settings.upstreamUrl, Settings.token);
        } else {
            ui.reset(new ConnectScreen());
        }
        display.setCurrent(ui);
        // 后台查一次新版本(只画小红点,不弹窗);演示模式不联网
        if (!isDemo()) {
            UpdateCheck.start(session);
        }
    }

    /**
     * 零配置:打包时在 MANIFEST 写入 J2QQ-OneBot: ws://host:port/path
     * (可再加 J2QQ-Token),客户端用它覆盖默认地址,用户装上就能连。
     * 这条机制是从旧的 applyServerProperty 升级来的。
     */
    private void applyUpstreamProperty() {
        try {
            String url = getAppProperty("J2QQ-OneBot");
            if (url != null && url.trim().length() > 0) {
                Settings.forcedUrl = url.trim();
            }
            String tk = getAppProperty("J2QQ-Token");
            if (tk != null) {
                Settings.forcedToken = tk.trim();
            }
            if (Settings.forcedUrl != null && Settings.forcedUrl.length() > 0) {
                Settings.upstreamUrl = Settings.forcedUrl;
                Settings.token = Settings.forcedToken == null ? "" : Settings.forcedToken;
            }
        } catch (Exception ignored) {
        }
    }

    /** 离线演示模式:由 MANIFEST 的 J2QQ-Demo 属性控制 */
    private boolean isDemo() {
        try {
            return "true".equalsIgnoreCase(getAppProperty("J2QQ-Demo"));
        } catch (Exception e) {
            return false;
        }
    }

    public void pauseApp() {
        if (session != null) {
            session.setForeground(false);
        }
        // 默认保持连接(和旧行为一致);关闭「后台保持连接」后,
        // 挂起即断网,resume 时走重连探活,避免白耗电。
        if (!Settings.keepAlive && session != null && !session.demoMode) {
            pausedDisconnect = true;
            session.flushChatsNow();
            session.disconnect();
            if (ui != null) {
                ui.onConnectionLost();
            }
        }
    }

    public void destroyApp(boolean unconditional) {
        if (session != null) {
            session.flushChatsNow();
            session.disconnect();
        }
        notifyDestroyed();
    }

    public Display getDisplay() {
        return display;
    }

    public Session getSession() {
        return session;
    }

    public UIManager getUI() {
        return ui;
    }

    /**
     * 应用版本号:优先读 MIDP 属性(MIDlet-Version 由构建脚本从仓库根目录
     * VERSION 注入到 jar manifest / jad),属性缺失时退回同一份 VERSION
     * 编译进来的 BuildInfo。
     */
    public String getVersion() {
        try {
            String v = getAppProperty("MIDlet-Version");
            if (v != null && v.length() > 0) {
                return v;
            }
        } catch (Exception e) {
            // 宿主没给这个属性时退回编译期注入的版本号
        }
        return BuildInfo.VERSION;
    }

    /**
     * 打开原生 TextBox 编辑器。
     * 带键盘手机按确定键(或点按输入框)时使用,可享受系统输入法。
     */
    public void openEditor(String title, String value, int maxLen, int constraints, Object tag) {
        String v = value == null ? "" : value;
        if (v.length() > maxLen) {
            v = v.substring(0, maxLen);
        }
        editor = new TextBox(title, v, maxLen, constraints);
        editor.addCommand(cmdOk);
        editor.setCommandListener(this);
        ui.setEditorTag(tag);
        display.setCurrent(editor);
    }

    public void commandAction(Command c, Displayable d) {
        if (c == cmdOk && d == editor) {
            ui.finishEditor(editor.getString());
            display.setCurrent(ui);
        }
    }
}
