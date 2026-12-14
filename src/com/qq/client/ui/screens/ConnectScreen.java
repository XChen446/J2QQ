package com.qq.client.ui.screens;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.TextField;

import com.qq.client.Settings;
import com.qq.client.ui.Button;
import com.qq.client.ui.Field;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 连接页:填协议端的 ws:// 地址与 access_token。
 *
 * 这是取代旧 LoginScreen / QrLoginScreen / RegisterScreen 的那一个页面。
 * 三页变一页不是简化,是去掉了一个不存在的东西:改用 OneBot 之后,
 * 手机端不再有"账号密码"和"注册"—— QQ 的登录由协议端负责,
 * 客户端只需要知道"连到哪个 ws://、带什么 token"。
 */
public class ConnectScreen extends Screen {

    private final Field fUrl = new Field("地址");
    private final Field fToken = new Field("Token");
    private final Button btnConnect = new Button("连 接");

    public ConnectScreen() {
        title = "连接协议端";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        int cx = 12;
        int cw = w - 24;

        fUrl.showLabel = false;
        fUrl.maxLen = 120;
        fUrl.openNativeOnFire = false;
        fUrl.x = cx;
        fUrl.y = 76;
        fUrl.width = cw;
        fUrl.height = 36;
        fUrl.setValue(Settings.upstreamUrl);
        fUrl.label = "ws://192.168.1.10:3001";

        fToken.showLabel = false;
        fToken.secret = true;
        fToken.maxLen = 80;
        fToken.openNativeOnFire = false;
        fToken.x = cx;
        fToken.y = 136;
        fToken.width = cw;
        fToken.height = 36;
        fToken.setValue(Settings.token);
        fToken.label = "access_token(可留空)";

        btnConnect.x = cx;
        btnConnect.y = 194;
        btnConnect.width = cw;
        btnConnect.height = 40;
        btnConnect.action = new Runnable() {
            public void run() {
            doConnect();
            }
        };
        fToken.onEnter = new Runnable() {
            public void run() {
                doConnect();
            }
        };

        add(fUrl);
        add(fToken);
        add(btnConnect);
        setFocus(fUrl);
    }

    private void doConnect() {
        String url = fUrl.trimValue();
        if (url.length() == 0) {
            ui.alert("请填写协议端地址\n例如 ws://192.168.1.10:3001");
            return;
        }
        if (url.toLowerCase().startsWith("wss://")) {
            ui.alert("J2ME 没有 TLS,连不了 wss://\n请让协议端另外开一个 ws:// 端口");
            return;
        }
        Settings.upstreamUrl = url;
        Settings.token = fToken.trimValue();
        Settings.save();
        ui.reset(new HomeScreen());
        session.connect(Settings.upstreamUrl, Settings.token);
    }

    public void paint(Graphics g) {
        paintTitle(g);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("协议端(如 NapCat / Lagrange)的 WebSocket 地址", 14, 40,
                Graphics.TOP | Graphics.LEFT);
        g.drawString("上报格式需为 array,并打开『上报自身消息』", 14, 56,
                Graphics.TOP | Graphics.LEFT);

        g.setFont(UI.F_SMALL_B);
        g.setColor(UI.C_TEXT);
        g.drawString("上游地址", 14, 60 + 12, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("ws:// 开头,端口与 token 见协议端配置", w - 14, 60 + 12,
                Graphics.TOP | Graphics.RIGHT);

        UI.card(g, 8, 70, w - 16, 110);
        fUrl.paint(g);
        g.setColor(UI.C_LINE);
        g.drawLine(12, 120, w - 12, 120);
        fToken.paint(g);

        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("Token(可留空)", 14, 124, Graphics.TOP | Graphics.LEFT);

        btnConnect.paint(g);

        g.setColor(UI.C_DIM);
        g.setFont(UI.F_SMALL);
        g.drawString("连上之后在『我的 → 诊断』里能看到 self_id", 14, 246,
                Graphics.TOP | Graphics.LEFT);
        paintSoftbar(g, "连接", "退出");
    }

    public void onSoft1() {
        doConnect();
    }
}
