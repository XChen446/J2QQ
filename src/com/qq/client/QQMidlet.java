package com.qq.client;

import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.TextBox;
import javax.microedition.midlet.MIDlet;

import com.qq.client.net.Protocol;
import com.qq.client.ui.UIManager;
import com.qq.client.ui.screens.ChatScreen;
import com.qq.client.ui.screens.HomeScreen;
import com.qq.client.ui.screens.LoginScreen;

/**
 * J2QQ 客户端入口(MIDlet)。
 * 整个界面是一个自绘的全屏 Canvas(UIManager),各界面为 Screen。
 * 若 MANIFEST 含 J2QQ-Demo: true,则以离线演示模式启动(不连服务器,内置演示数据)。
 */
public class QQMidlet extends MIDlet implements CommandListener {

    private Display display;
    private Session session;
    private UIManager ui;
    private Command cmdOk;
    private TextBox editor; // 原生文本编辑器(带键盘手机输入用)

    public void startApp() {
        if (ui == null) {
            display = Display.getDisplay(this);
            session = new Session(this);
            ui = new UIManager(display, session);
            cmdOk = new Command("确定", Command.OK, 1);
            Settings.load();
            applyServerProperty();
            if (isDemo()) {
                seedDemo();
                ui.push(new HomeScreen());
            } else {
                ui.push(new LoginScreen());
            }
            display.setCurrent(ui);
        }
    }

    /**
     * 零配置:打包时在 MANIFEST 写入 J2QQ-Server: 主机:端口,
     * 客户端用它覆盖默认服务器地址,用户打开即用。
     */
    private void applyServerProperty() {
        try {
            String srv = getAppProperty("J2QQ-Server");
            if (srv == null || srv.trim().length() == 0) {
                return;
            }
            srv = srv.trim();
            int c = srv.indexOf(':');
            if (c < 0) {
                Settings.forcedServer = srv;
                Settings.server = srv;
            } else {
                Settings.forcedServer = srv.substring(0, c);
                Settings.forcedPort = srv.substring(c + 1);
                Settings.server = Settings.forcedServer;
                Settings.port = Settings.forcedPort;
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

    /** 填充演示数据:好友/群/聊天记录,全部本地,不连网络 */
    private void seedDemo() {
        session.demoMode = true;
        session.user = "演示账号";
        session.status = Protocol.ST_ONLINE;

        Friend f1 = new Friend("小明");
        f1.status = Protocol.ST_ONLINE;
        f1.unread = 3;
        Friend f2 = new Friend("小红");
        f2.status = Protocol.ST_BUSY;
        Friend f3 = new Friend("阿强");
        f3.status = Protocol.ST_AWAY;
        Friend g1 = new Friend("技术交流群");
        g1.kind = 1;
        session.friends.addElement(f1);
        session.friends.addElement(f2);
        session.friends.addElement(f3);
        session.friends.addElement(g1);

        long t = System.currentTimeMillis() / 1000;

        ChatScreen c1 = session.getChat("小明");
        c1.addMessageEx("小明", "你好!这是 J2QQ 的离线演示模式", true, t - 600, "D1");
        c1.addMessageEx("演示账号", "不连服务器,所有界面都可以随便点", false, t - 540, "D2");
        c1.addMessageEx("小明", "气泡、时间戳、表情面板、撤回都在这里", true, t - 480, "D3");
        c1.addSystemLine("小明 戳了戳你");
        c1.addMessageEx("演示账号", "试试输入框发送,长按自己的气泡还能撤回", false, t - 300, "D4");
        c1.addMessageEx("小明", "[img]demo", true, t - 240, "D5");
        c1.addMessageEx("演示账号", "图片消息会显示在气泡里,真实聊天中会下载网络图片", false, t - 200, "D6");

        ChatScreen cg = session.getChat("技术交流群");
        cg.addMessageEx("技术交流群", "欢迎加入本群!", true, t - 900, "D7");
        cg.addMessageEx("技术交流群", "群聊条目是紫色圆点 + 『群聊』标识", true, t - 800, "D8");
    }

    public void pauseApp() {
        // 挂起时无需特殊处理
    }

    public void destroyApp(boolean unconditional) {
        if (session != null) {
            session.close();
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

    public String getVersion() {
        try {
            String v = getAppProperty("MIDlet-Version");
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 打开原生 TextBox 编辑器。
     * 带键盘手机按确定键(或方向键选中输入框后按确定)时使用,
     * 可享受系统输入法(拼音/T9);触屏设备则用自绘虚拟键盘。
     */
    public void openEditor(String title, String value, int maxLen, int constraints, Object tag) {
        editor = new TextBox(title, value, maxLen, constraints);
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
