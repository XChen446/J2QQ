package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.model.Friend;
import com.qq.client.net.Json;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Button;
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

    private static final int STATE_LOADING = 0;
    private static final int STATE_READY = 1;
    private static final int STATE_ERROR = 2;

    private static final int MARGIN = 12;
    private static final int HERO_H = 166;
    private static final int AVATAR_D = 80;
    private static final int ROW_H = 46;
    private static final int BAR_EXTRA = 14;

    /** 会话键;null 表示看自己 */
    private final String key;
    private final Button btnChat = new Button("发消息");
    private final Button btnClose = new Button("关闭");
    private String shownName = "";
    private long shownId = 0;
    private boolean shownGroup = false;
    private boolean self = false;

    private int state = STATE_LOADING;
    private String errorText = "";
    private final String[] rowLabels = new String[4];
    private final String[] rowValues = new String[4];
    private int rowCount = 0;
    private int barRow = -1;
    private int memberCount = 0;
    private int memberMax = 0;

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
        int cx = MARGIN;
        int cw = w - MARGIN * 2;
        btnChat.x = cx;
        btnChat.y = h - 116;
        btnChat.width = cw;
        btnChat.height = 38;
        btnClose.x = cx;
        btnClose.y = h - 70;
        btnClose.width = cw;
        btnClose.height = 38;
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
        title = self ? "我的资料" : (shownGroup ? "群资料" : "个人资料");
        state = STATE_LOADING;
        errorText = "";
        rowCount = 0;
        barRow = -1;
        memberCount = 0;
        memberMax = 0;
        btnChat.visible = !self;
        btnChat.label = shownGroup ? "进入群聊" : "发消息";
        setFocus(btnChat.visible ? btnChat : btnClose);
        if (session.demoMode) {
            if (shownGroup) {
                setGroupRows(shownId, 12, 0);
            } else {
                setUserRows(shownId, "未知", 0, 0);
            }
            state = STATE_READY;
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
        // 「我的」页也会用 qq 自己的 key 打开资料页,不能只认 key==null
        if (!shownGroup && session.qq > 0 && shownId == session.qq) {
            self = true;
        }
    }

    public void paint(Graphics g) {
        paintTitle(g);

        int cx = w / 2;
        int cardX = MARGIN;
        int cardW = w - MARGIN * 2;
        int cardTop = UI.TITLE_H + 54;
        int coverBottom = cardTop + 34;
        UI.fillVGradient(g, 0, UI.TITLE_H, w, coverBottom - UI.TITLE_H,
                0xDDF2FE, UI.C_BG);

        UI.card(g, cardX, cardTop, cardW, HERO_H);

        int d = AVATAR_D;
        int ax = cx - d / 2;
        int ay = cardTop + 14;

        // 头像外圈:浅蓝光晕 + 白色相框,群头像是圆形、用户头像是圆角方形
        int ox = ax - 6;
        int oy = ay - 6;
        int od = d + 12;
        int ix = ax - 2;
        int iy = ay - 2;
        int id = d + 4;
        if (shownGroup) {
            g.setColor(0xDDF2FE);
            g.fillArc(ox, oy, od, od, 0, 360);
            g.setColor(UI.C_CARD);
            g.fillArc(ix, iy, id, id, 0, 360);
            AvatarView.drawGroup(g, ax, ay, d, UI.C_QQ, shownName, shownId);
        } else {
            g.setColor(0xDDF2FE);
            g.fillRoundRect(ox, oy, od, od, 20, 20);
            g.setColor(UI.C_CARD);
            g.fillRoundRect(ix, iy, id, id, 14, 14);
            AvatarView.draw(g, ax, ay, d, UI.nameColor(shownName), shownName, shownId);
        }

        String nm = shownName;
        if (nm.length() == 0) {
            nm = state == STATE_LOADING ? "加载中…" : "未命名";
        }
        g.setFont(UI.F_LARGE);
        g.setColor(UI.C_TEXT);
        g.drawString(fitText(nm, UI.F_LARGE, cardW - 32), cx,
                cardTop + 14 + d + 6, Graphics.TOP | Graphics.HCENTER);

        String idText = shownId > 0
                ? (shownGroup ? "群 " : "QQ ") + shownId
                : (shownGroup ? "群聊" : "QQ");
        drawChip(g, cx, cardTop + 132, idText);

        int detailY = cardTop + HERO_H + 12;
        if (state == STATE_LOADING) {
            drawStatusCard(g, cardX, detailY, cardW, "正在获取资料…", true);
        } else if (state == STATE_ERROR) {
            drawStatusCard(g, cardX, detailY, cardW,
                    errorText.length() == 0 ? "拿不到资料" : errorText, false);
        } else {
            paintDetails(g, cardX, detailY, cardW);
        }

        if (btnChat.visible) {
            btnChat.paint(g);
        }
        btnClose.paint(g);
        paintSoftbar(g, "刷新", "返回");
    }

    private void paintDetails(Graphics g, int cardX, int detailY, int cardW) {
        int detailH = rowCount * ROW_H + (barRow >= 0 ? BAR_EXTRA : 0);
        if (detailH < ROW_H) {
            detailH = ROW_H;
        }
        UI.card(g, cardX, detailY, cardW, detailH);
        int ry = detailY;
        for (int i = 0; i < rowCount; i++) {
            int rh = ROW_H + (i == barRow ? BAR_EXTRA : 0);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            String label = rowLabels[i] == null ? "" : rowLabels[i];
            g.drawString(label, cardX + 16,
                    ry + (ROW_H - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.LEFT);

            g.setFont(UI.F_MED);
            int valueMax = cardW - 32 - UI.F_SMALL.stringWidth(label) - 12;
            String value = fitText(rowValues[i] == null ? "" : rowValues[i],
                    UI.F_MED, valueMax);
            g.setColor(UI.C_TEXT);
            g.drawString(value, cardX + cardW - 16,
                    ry + (ROW_H - UI.F_MED.getHeight()) / 2,
                    Graphics.TOP | Graphics.RIGHT);

            if (i == barRow) {
                int bx = cardX + 16;
                int bw = cardW - 32;
                int by = ry + ROW_H - 12;
                g.setColor(UI.C_LINE);
                g.fillRoundRect(bx, by, bw, 6, 6, 6);
                int fill = 0;
                if (memberMax > 0 && memberCount > 0) {
                    long scaled = (long) bw * memberCount / memberMax;
                    fill = scaled > bw ? bw : (int) scaled;
                }
                if (fill > 0) {
                    g.setColor(UI.C_ACCENT);
                    g.fillRoundRect(bx, by, fill, 6, 6, 6);
                }
            }
            if (i < rowCount - 1) {
                g.setColor(UI.C_LINE);
                g.drawLine(cardX + 16, ry + rh - 1, cardX + cardW - 16, ry + rh - 1);
            }
            ry += rh;
        }
    }

    private void drawStatusCard(Graphics g, int x, int y, int cw, String msg,
                                boolean center) {
        if (center) {
            UI.card(g, x, y, cw, 64);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(msg, x + cw / 2, y + (64 - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
            return;
        }
        Vector lines = new Vector();
        UI.wrap(msg, UI.F_SMALL, cw - 32, lines);
        if (lines.size() == 0) {
            lines.addElement(msg);
        }
        int show = Math.min(lines.size(), 3);
        int lh = UI.F_SMALL.getHeight() + 4;
        int ch = 16 + show * lh + 16;
        if (ch < 64) {
            ch = 64;
        }
        UI.card(g, x, y, cw, ch);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        int ty = y + (ch - show * lh) / 2;
        for (int i = 0; i < show; i++) {
            g.drawString((String) lines.elementAt(i), x + 16, ty + i * lh,
                    Graphics.TOP | Graphics.LEFT);
        }
    }

    private void drawChip(Graphics g, int cx, int y, String text) {
        if (text.length() == 0) {
            return;
        }
        g.setFont(UI.F_SMALL);
        int tw = UI.F_SMALL.stringWidth(text);
        int cw = tw + 24;
        int ch = 22;
        g.setColor(UI.C_SEL_BG);
        g.fillRoundRect(cx - cw / 2, y, cw, ch, ch, ch);
        g.setColor(UI.C_ACCENT_D);
        g.drawString(text, cx, y + (ch - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    private void setGroupRows(long id, int mc, int max) {
        rowCount = 2;
        barRow = -1;
        rowLabels[0] = "群号";
        rowValues[0] = id > 0 ? Long.toString(id) : "—";
        rowLabels[1] = "群成员";
        if (mc <= 0 && max <= 0) {
            rowValues[1] = "—";
        } else {
            StringBuffer b = new StringBuffer();
            b.append(mc);
            if (max > 0) {
                b.append(" / ").append(max);
            }
            b.append(" 人");
            rowValues[1] = b.toString();
        }
        if (max > 0 && mc >= 0) {
            memberCount = mc;
            memberMax = max;
            barRow = 1;
        }
    }

    private void setUserRows(long id, String sex, int age, int level) {
        rowCount = 4;
        barRow = -1;
        rowLabels[0] = "QQ 号";
        rowValues[0] = id > 0 ? Long.toString(id) : "—";
        rowLabels[1] = "性别";
        rowValues[1] = sex;
        rowLabels[2] = "年龄";
        rowValues[2] = age > 0 ? Integer.toString(age) : "—";
        rowLabels[3] = "等级";
        rowValues[3] = level > 0 ? Integer.toString(level) : "—";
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
            state = STATE_ERROR;
            errorText = err;
            rowCount = 0;
            barRow = -1;
            repaint();
            return;
        }
        HashtableShim h = new HashtableShim(payload);
        if (isGroup) {
            String name = h.str("group_name");
            if (name.length() > 0) {
                shownName = name;
            }
            setGroupRows(id, h.integer("member_count", 0),
                    h.integer("max_member_count", 0));
        } else {
            String nick = h.str("nickname");
            if (nick.length() > 0) {
                shownName = nick;
            }
            setUserRows(id, sexText(h.str("sex")), h.integer("age", 0),
                    h.integer("qq_level", 0));
        }
        state = STATE_READY;
        repaint();
    }

    private static String fitText(String s, Font f, int maxW) {
        if (s == null || s.length() == 0 || maxW <= 0) {
            return "";
        }
        String t = s;
        int nl = t.indexOf('\n');
        if (nl >= 0) {
            t = t.substring(0, nl) + " ...";
        }
        if (f.stringWidth(t) <= maxW) {
            return t;
        }
        String dots = "...";
        int dotsW = f.stringWidth(dots);
        if (dotsW > maxW) {
            return "";
        }
        StringBuffer b = new StringBuffer();
        for (int i = 0; i < t.length(); i++) {
            if (f.substringWidth(t, 0, i + 1) + dotsW > maxW) {
                break;
            }
            b.append(t.charAt(i));
        }
        return b.toString() + dots;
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
