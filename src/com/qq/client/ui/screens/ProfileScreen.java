package com.qq.client.ui.screens;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.model.Friend;
import com.qq.client.net.Json;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Button;
import com.qq.client.ui.Label;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 资料页。数据来自 get_stranger_info(私聊)或 get_group_info(群)。
 *
 * 和旧版的差别:旧版把"在线状态 / 好友数 / 注册时间 / 是否好友"当资料显示,
 * 那四个字段都是私有协议自己造的;OneBot 的 get_stranger_info 只有
 * 昵称 / 性别 / 年龄 / 等级这几个真实存在的属性,群则只有群名与人数。
 * 这里照着真实返回画,不再编造。
 */
public class ProfileScreen extends Screen {

    /** 会话键;null 表示看自己 */
    private final String key;
    private final Button btnChat = new Button("发消息");
    private final Button btnClose = new Button("关 闭");
    private final Label lblName = new Label("", UI.F_TITLE, UI.C_TEXT);
    private final Label lblId = new Label("", UI.F_SMALL, UI.C_DIM);
    private final Label lblLine1 = new Label("", UI.F_MED, UI.C_TEXT);
    private final Label lblLine2 = new Label("", UI.F_MED, UI.C_TEXT);
    private final Label lblLine3 = new Label("", UI.F_MED, UI.C_TEXT);
    private String shownName = "";
    private long shownId = 0;
    private boolean shownGroup = false;
    private boolean self = false;

    public ProfileScreen(String key) {
        this.key = key;
        title = "资料";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        int cx = 12;
        int cw = w - 24;
        int y0 = UI.TITLE_H + 70;
        lblName.x = cx; lblName.y = y0; lblName.width = cw; lblName.height = 24;
        lblId.x = cx; lblId.y = y0 + 26; lblId.width = cw; lblId.height = 18;
        lblLine1.x = cx; lblLine1.y = y0 + 54; lblLine1.width = cw; lblLine1.height = 22;
        lblLine2.x = cx; lblLine2.y = y0 + 78; lblLine2.width = cw; lblLine2.height = 22;
        lblLine3.x = cx; lblLine3.y = y0 + 102; lblLine3.width = cw; lblLine3.height = 22;

        btnChat.x = cx; btnChat.y = h - 116; btnChat.width = cw; btnChat.height = 38;
        btnClose.x = cx; btnClose.y = h - 70; btnClose.width = cw; btnClose.height = 38;
        btnClose.primary = false;
        btnChat.action = new Runnable() {
            public void run() {
                if (key != null) {
                    ui.push(session.getChat(key));
                } else if (session.qq > 0) {
                    ui.push(session.getChat(Friend.key(session.qq, Friend.KIND_PRIVATE)));
                }
            }
        };
        btnClose.action = new Runnable() {
            public void run() {
                ui.pop();
            }
        };
        add(btnChat);
        add(btnClose);
        setFocus(btnClose);
    }

    public void onShow() {
        resolveTarget();
        lblName.setText(shownName);
        lblId.setText("");
        lblLine1.setText("加载中...");
        lblLine2.setText("");
        lblLine3.setText("");
        btnChat.visible = !self;
        btnChat.label = shownGroup ? "进入群聊" : "发消息";
        if (session.demoMode) {
            lblId.setText((shownGroup ? "群 " : "QQ ") + shownId);
            lblLine1.setText(shownGroup ? "成员: 12 人" : "性别: 未知");
            lblLine2.setText(shownGroup ? "" : "年龄: —");
            repaint();
            return;
        }
        session.requestProfile(key == null
                ? Friend.key(session.qq, Friend.KIND_PRIVATE) : key);
        repaint();
    }

    private void resolveTarget() {
        if (key == null) {
            self = true;
            shownGroup = false;
            shownId = session.qq;
            shownName = session.user == null ? "" : session.user;
            return;
        }
        self = false;
        shownGroup = session.isGroup(key);
        shownId = Friend.idOf(key);
        shownName = session.displayName(key);
    }

    public void paint(Graphics g) {
        paintTitle(g);
        int cx = w / 2;
        if (shownGroup) {
            AvatarView.drawGroup(g, cx - 32, UI.TITLE_H + 12, 64,
                    UI.C_QQ, shownName, shownId);
        } else {
            AvatarView.draw(g, cx - 32, UI.TITLE_H + 12, 64,
                    UI.nameColor(shownName), shownName, shownId);
        }
        lblName.paint(g);
        lblId.paint(g);
        lblLine1.paint(g);
        lblLine2.paint(g);
        lblLine3.paint(g);
        if (btnChat.visible) {
            btnChat.paint(g);
        }
        btnClose.paint(g);
        paintSoftbar(g, "刷新", "返回");
    }

    public void onSoft1() {
        onShow();
    }

    public void onEvent(int evt, Object data) {
        if (evt != Session.EVT_PROF) {
            return;
        }
        Object[] o = (Object[]) data;
        long id = ((Long) o[0]).longValue();
        boolean isGroup = Boolean.TRUE.equals(o[1]);
        Object payload = o[2];
        String err = o[3] == null ? "" : (String) o[3];
        if (id != shownId || isGroup != shownGroup) {
            return;
        }
        if (payload == null) {
            lblLine1.setText(err.length() == 0 ? "拿不到资料" : err);
            lblLine2.setText("");
            lblLine3.setText("");
            repaint();
            return;
        }
        HashtableShim h = new HashtableShim(payload);
        lblId.setText((isGroup ? "群 " : "QQ ") + id);
        if (isGroup) {
            String name = h.str("group_name");
            if (name.length() > 0) {
                shownName = name;
                lblName.setText(name);
            }
            int mc = h.integer("member_count", 0);
            int max = h.integer("max_member_count", 0);
            lblLine1.setText("成员: " + mc + (max > 0 ? " / " + max : "") + " 人");
            lblLine2.setText("");
            lblLine3.setText("");
        } else {
            String nick = h.str("nickname");
            if (nick.length() > 0) {
                shownName = nick;
                lblName.setText(nick);
            }
            lblLine1.setText("性别: " + sexText(h.str("sex")));
            int age = h.integer("age", 0);
            lblLine2.setText("年龄: " + (age > 0 ? Integer.toString(age) : "—"));
            int lv = h.integer("qq_level", 0);
            lblLine3.setText(lv > 0 ? "等级: " + lv : "");
        }
        repaint();
    }

    private static String sexText(String sex) {
        if ("male".equals(sex)) {
            return "男";
        }
        if ("female".equals(sex)) {
            return "女";
        }
        return "未知";
    }

    /** 薄封装:把 Json 对象当字段读,避免在界面里到处 Json.xxx(map(...), ...) */
    private static final class HashtableShim {

        private final Object root;

        HashtableShim(Object root) {
            this.root = root;
        }

        String str(String k) {
            return Json.str(root, k);
        }

        int integer(String k, int def) {
            return Json.integer(root, k, def);
        }
    }
}
