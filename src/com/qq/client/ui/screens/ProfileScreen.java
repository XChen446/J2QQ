package com.qq.client.ui.screens;

import java.util.Calendar;
import java.util.Date;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Friend;
import com.qq.client.Session;
import com.qq.client.net.Protocol;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Button;
import com.qq.client.ui.Label;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 个人信息:账号 / 状态 / 好友数 / 注册时间 / 关系,可跳转空间与聊天 */
public class ProfileScreen extends Screen {

    private final String target; // 查看对象;null=自己
    private final Button btnSpace = new Button("查看空间");
    private final Button btnChat = new Button("发消息");
    private final Button btnClose = new Button("关 闭");
    private final Label lblName = new Label("", UI.F_TITLE, UI.C_TEXT);
    private final Label lblStatus = new Label("", UI.F_MED, UI.C_TEXT);
    private final Label lblFriend = new Label("", UI.F_MED, UI.C_TEXT);
    private final Label lblReg = new Label("", UI.F_MED, UI.C_TEXT);
    private final Label lblRel = new Label("", UI.F_MED, UI.C_TEXT);
    private String targetName = "";

    public ProfileScreen(String target) {
        this.target = target;
        title = "个人资料";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        int cx = 10, cw = w - 20;
        lblName.x = cx; lblName.y = 30; lblName.width = cw; lblName.height = 24;
        lblStatus.x = cx; lblStatus.y = 62; lblStatus.width = cw; lblStatus.height = 22;
        lblFriend.x = cx; lblFriend.y = 88; lblFriend.width = cw; lblFriend.height = 22;
        lblReg.x = cx; lblReg.y = 114; lblReg.width = cw; lblReg.height = 22;
        lblRel.x = cx; lblRel.y = 140; lblRel.width = cw; lblRel.height = 22;
        btnSpace.x = cx; btnSpace.y = 172; btnSpace.width = cw; btnSpace.height = 36;
        btnChat.x = cx; btnChat.y = 212; btnChat.width = cw; btnChat.height = 36;
        btnChat.primary = false;
        btnClose.x = cx; btnClose.y = 252; btnClose.width = cw; btnClose.height = 36;
        btnClose.primary = false;
        btnSpace.action = new Runnable() {
            public void run() {
                ui.push(new SpaceScreen(targetName));
            }
        };
        btnChat.action = new Runnable() {
            public void run() {
                ui.push(session.getChat(targetName));
            }
        };
        btnClose.action = new Runnable() {
            public void run() {
                ui.pop();
            }
        };
        add(btnSpace);
        add(btnChat);
        add(btnClose);
        setFocus(btnSpace);
    }

    public void onShow() {
        targetName = target == null ? session.user : target;
        lblName.setText(targetName == null ? "" : targetName);
        lblStatus.setText("加载中...");
        lblFriend.setText("");
        lblReg.setText("");
        lblRel.setText("");
        if (session.demoMode) {
            fillDemo();
            return;
        }
        session.sendProf(targetName);
        repaint();
    }

    private void fillDemo() {
        boolean self = targetName == null || targetName.equals(session.user);
        lblStatus.setText("状态: 在线(在线)");
        lblFriend.setText("好友: 3 人");
        lblReg.setText("注册时间: " + fmtDate(System.currentTimeMillis() / 1000 - 30L * 24 * 3600));
        lblRel.setText(self ? "关系: 这就是你自己" : "关系: 你们是好友");
        btnChat.visible = !self;
        repaint();
    }

    public void paint(Graphics g) {
        paintTitle(g);
        int cx = w / 2;
        Friend pf = targetName == null ? null : session.getFriend(targetName);
        long qq = targetName != null && targetName.equals(session.user) ? session.qq
                : (pf == null ? 0 : pf.qq);
        AvatarView.draw(g, cx - 48, 30, 34, UI.C_ACCENT, targetName == null ? "" : targetName, qq);
        g.setFont(UI.F_TITLE);
        g.setColor(UI.C_TEXT);
        g.drawString(targetName == null ? "" : targetName, cx - 6, 34, Graphics.TOP | Graphics.LEFT);
        lblStatus.paint(g);
        lblFriend.paint(g);
        lblReg.paint(g);
        lblRel.paint(g);
        btnSpace.paint(g);
        btnChat.paint(g);
        btnClose.paint(g);
        paintSoftbar(g, "刷新", "返回");
    }

    public void onSoft1() {
        onShow();
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_PROF) {
            Object[] o = (Object[]) data;
            String name = (String) o[0];
            if (!name.equals(targetName)) {
                return;
            }
            int st = ((Integer) o[1]).intValue();
            int fc = ((Integer) o[2]).intValue();
            long rt = ((Long) o[3]).longValue();
            int on = ((Integer) o[4]).intValue();
            int isF = ((Integer) o[5]).intValue();
            lblStatus.setText("状态: " + Protocol.statusName(st) + (on == 1 ? "(在线)" : "(离线)"));
            lblFriend.setText("好友: " + fc + " 人");
            lblReg.setText("注册时间: " + fmtDate(rt));
            lblRel.setText(isF == 1 ? "关系: 你们是好友" : "关系: 尚未添加好友");
            btnChat.visible = !name.equals(session.user);
            repaint();
        } else if (evt == Session.EVT_SYS) {
            lblStatus.setText((String) data);
            repaint();
        }
    }

    private static String fmtDate(long t) {
        if (t <= 0) {
            return "未知";
        }
        Calendar cal = Calendar.getInstance();
        cal.setTime(new Date(t * 1000L));
        int y = cal.get(Calendar.YEAR);
        int mo = cal.get(Calendar.MONTH) + 1;
        int d = cal.get(Calendar.DAY_OF_MONTH);
        StringBuffer b = new StringBuffer();
        b.append(y).append('-');
        if (mo < 10) {
            b.append('0');
        }
        b.append(mo).append('-');
        if (d < 10) {
            b.append('0');
        }
        b.append(d);
        return b.toString();
    }
}
