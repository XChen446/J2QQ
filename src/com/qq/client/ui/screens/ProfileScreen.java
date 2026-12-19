package com.qq.client.ui.screens;

import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.model.Friend;
import com.qq.client.model.GroupMember;
import com.qq.client.net.Json;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Button;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 资料页。数据来自 get_stranger_info / get_group_info,以及标准扩展
 * get_group_member_list / get_group_member_info 和可选的群文件统计、名片赞。
 *
 * 页面只展示协议端真实返回的字段:群公告来自 group_memo、群备注来自
 * group_remark、群文件来自 get_group_file_system_info;拿不到就不显示,
 * 不造在线状态、好友数、特权、QQ 空间这类 OneBot 标准没有的数据。
 *
 * 内容超过可视区时在标题栏与底部按钮之间滚动(触摸拖动或上下键)。
 */
public class ProfileScreen extends Screen {

    private static final int STATE_LOADING = 0;
    private static final int STATE_READY = 1;
    private static final int STATE_ERROR = 2;
    private static final int STATE_NONE = 3;

    private static final int MARGIN = 12;
    private static final int ROW_H = 46;
    private static final int BAR_EXTRA = 14;
    private static final int COVER_GAP = 76;
    private static final int BASE_Y = UI.TITLE_H + COVER_GAP;
    private static final int MAX_ROWS = 12;
    private static final int MEMBER_COLS = 5;
    private static final int MEMBER_HEADER = 34;
    private static final int MAX_MEMBERS = 15;

    /** 会话键;null 表示看自己 */
    private final String key;
    /** 从群聊进入时携带的群键;用于补 get_group_member_info 的群内资料 */
    private final String groupKey;
    private final Button btnChat = new Button("发消息");
    private final Button btnClose = new Button("关闭");

    private String shownName = "";
    private long shownId = 0;
    private boolean shownGroup = false;
    private boolean self = false;
    private long groupContextId = 0;

    private int profState = STATE_LOADING;
    private String profError = "";
    private String groupRemark = "";
    private String groupMemo = "";
    private String groupDesc = "";
    private long groupCreateTime = 0;
    private int groupLevel = 0;
    private int groupAllShut = 0;
    private boolean hasGroupRemark = false;
    private boolean hasGroupMemo = false;
    private boolean hasGroupDesc = false;
    private boolean hasGroupLevel = false;
    private boolean hasGroupAllShut = false;

    private int fileCount = -1;
    private int fileLimit = -1;

    private String userSex = "未知";
    private int userAge = 0;
    private int userLevel = 0;
    private String userQid = "";
    private String userSign = "";
    private String userStatus = "";
    private long userRegTime = 0;
    private boolean hasVip = false;
    private int userVipLevel = 0;
    private int likeCount = -1;

    private final String[] rowLabels = new String[MAX_ROWS];
    private final String[] rowValues = new String[MAX_ROWS];
    private int rowCount = 0;
    private int barRow = -1;
    private int memberCount = 0;
    private int memberMax = 0;

    private final String[] gmLabels = new String[8];
    private final String[] gmValues = new String[8];
    private int gmRowCount = 0;
    private int gmState = STATE_NONE;
    private GroupMember gm = null;
    private String gmError = "";

    private int membersState = STATE_NONE;
    private Vector members = null;
    private String membersError = "";

    private boolean loadedOnce = false;
    private int scrollPx = 0;
    private int pressY = -1;
    private int pressScroll = 0;
    private boolean dragged = false;
    private int tapMember = -1;

    public ProfileScreen(String key) {
        this.key = key;
        this.groupKey = null;
        title = "资料";
    }

    public ProfileScreen(String key, String groupKey) {
        this.key = key;
        this.groupKey = groupKey;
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
        title = self ? "我的资料" : (shownGroup ? "群资料"
                : (groupContextId > 0 ? "群成员资料" : "个人资料"));
        btnChat.visible = !self;
        btnChat.label = shownGroup ? "进入群聊" : "发消息";
        setFocus(btnChat.visible ? btnChat : btnClose);
        if (loadedOnce) {
            // 从成员资料页返回时保留已加载内容和滚动位置;刷新走 onSoft1
            repaint();
            return;
        }
        loadedOnce = true;
        resetData();
        scrollPx = 0;
        pressY = -1;
        tapMember = -1;
        dragged = false;
        if (session.demoMode) {
            if (shownGroup) {
                memberCount = 12;
                memberMax = 0;
                rebuildGroupRows();
            } else {
                userSex = "未知";
                userAge = 0;
                userLevel = 0;
                rebuildUserRows();
            }
            profState = STATE_READY;
            repaint();
            return;
        }
        session.requestProfile(key == null
                ? Friend.key(session.qq, Friend.KIND_PRIVATE) : key);
        if (shownGroup) {
            membersState = STATE_LOADING;
            session.requestGroupMembers(shownId);
            session.requestGroupFileInfo(shownId);
        } else {
            if (shownId > 0) {
                session.requestProfileLike(shownId);
            }
            if (groupContextId > 0) {
                gmState = STATE_LOADING;
                session.requestGroupMemberInfo(groupContextId, shownId);
            }
        }
        repaint();
    }

    private void resolveTarget() {
        if (key == null) {
            self = true;
            shownGroup = false;
            shownId = session.qq;
            shownName = session.user == null ? "" : session.user;
        } else {
            self = false;
            shownGroup = session.isGroup(key);
            shownId = Friend.idOf(key);
            shownName = session.displayName(key);
            // 「我的」页也会用 qq 自己的 key 打开资料页,不能只认 key==null
            if (!shownGroup && session.qq > 0 && shownId == session.qq) {
                self = true;
            }
        }
        groupContextId = 0;
        if (!shownGroup && groupKey != null && session.isGroup(groupKey)) {
            groupContextId = Friend.idOf(groupKey);
        }
    }

    private void resetData() {
        profState = STATE_LOADING;
        profError = "";
        rowCount = 0;
        barRow = -1;
        memberCount = 0;
        memberMax = 0;
        groupRemark = "";
        groupMemo = "";
        groupDesc = "";
        groupCreateTime = 0;
        groupLevel = 0;
        groupAllShut = 0;
        hasGroupRemark = false;
        hasGroupMemo = false;
        hasGroupDesc = false;
        hasGroupLevel = false;
        hasGroupAllShut = false;
        fileCount = -1;
        fileLimit = -1;
        userSex = "未知";
        userAge = 0;
        userLevel = 0;
        userQid = "";
        userSign = "";
        userStatus = "";
        userRegTime = 0;
        hasVip = false;
        userVipLevel = 0;
        likeCount = -1;
        membersState = STATE_NONE;
        members = null;
        membersError = "";
        gmState = STATE_NONE;
        gm = null;
        gmError = "";
        gmRowCount = 0;
    }

    // ---------------- 绘制 ----------------

    public void paint(Graphics g) {
        paintTitle(g);

        int viewTop = UI.TITLE_H;
        int viewBottom = viewBottom();
        // 整段可视区做渐变:顶部是封面色,到底部自然过渡回背景色,
        // 避免卡片两侧出现一条突兀的封面色分界线。
        UI.fillVGradient(g, 0, viewTop, w, viewBottom - viewTop,
                0x5FD0F6, UI.C_BG);

        int max = maxScroll();
        if (scrollPx > max) {
            scrollPx = max;
        }
        if (scrollPx < 0) {
            scrollPx = 0;
        }

        int cardX = MARGIN;
        int cardW = w - MARGIN * 2;
        g.setClip(0, viewTop, w, viewBottom - viewTop);
        int y = BASE_Y - scrollPx;
        paintHero(g, cardX, cardW, y);
        y += heroHeight() + 12;
        if (shownGroup) {
            // 参考 QQ 聊天信息页:成员宫格先出现,群名称/备注/公告等资料在后
            int mh = memberCardHeight();
            if (mh > 0) {
                paintMemberCard(g, cardX, y, cardW, mh);
                y += mh + 12;
            }
            paintDetailsArea(g, cardX, y, cardW);
            y += detailHeight() + 12;
        } else {
            paintDetailsArea(g, cardX, y, cardW);
            y += detailHeight() + 12;
            int gh = gmCardHeight();
            if (gh > 0) {
                paintGmCard(g, cardX, y, cardW);
                y += gh + 12;
            }
        }
        g.setClip(0, 0, w, h);

        if (max > 0) {
            paintScrollbar(g, viewTop, viewBottom, max);
        }
        if (btnChat.visible) {
            btnChat.paint(g);
        }
        btnClose.paint(g);
        paintSoftbar(g, "刷新", "返回");
    }

    private int viewBottom() {
        int by = btnChat.visible ? btnChat.y : btnClose.y;
        return by - 8;
    }

    private int viewTop() {
        return UI.TITLE_H;
    }

    private int maxScroll() {
        int visible = viewBottom() - BASE_Y;
        int content = contentHeight();
        int max = content - visible;
        return max > 0 ? max : 0;
    }

    private int contentHeight() {
        int hgt = heroHeight() + 12;
        if (shownGroup) {
            int mh = memberCardHeight();
            if (mh > 0) {
                hgt += mh + 12;
            }
            hgt += detailHeight();
        } else {
            hgt += detailHeight();
            int gh = gmCardHeight();
            if (gh > 0) {
                hgt += 12 + gh;
            }
        }
        return hgt + 12;
    }

    private void paintScrollbar(Graphics g, int viewTop, int viewBottom, int max) {
        int content = contentHeight();
        int visible = viewBottom - viewTop;
        int trackH = visible - 8;
        int thumb = trackH * visible / content;
        if (thumb < 16) {
            thumb = 16;
        }
        if (thumb > trackH) {
            thumb = trackH;
        }
        int by = viewTop + 4 + (trackH - thumb) * scrollPx / max;
        g.setColor(0xCFD9E3);
        g.fillRoundRect(w - 5, by, 3, thumb, 2, 2);
    }

    private int avatarD() {
        return w >= 400 ? 96 : 80;
    }

    private int heroHeight() {
        return avatarD() + 86;
    }

    private int cardWidth() {
        return w - MARGIN * 2;
    }

    private void paintHero(Graphics g, int cardX, int cardW, int cardTop) {
        UI.card(g, cardX, cardTop, cardW, heroHeight());
        int d = avatarD();
        int cx = w / 2;
        int ax = cx - d / 2;
        int ay = cardTop + 14;

        // 头像外圈:浅蓝光晕 + 白色相框;群头像是圆形、用户头像是圆角方形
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
            nm = profState == STATE_LOADING ? "加载中…" : "未命名";
        }
        int nameY = cardTop + 14 + d + 6;
        g.setFont(UI.F_LARGE);
        g.setColor(UI.C_TEXT);
        g.drawString(fitText(nm, UI.F_LARGE, cardW - 32), cx, nameY,
                Graphics.TOP | Graphics.HCENTER);

        String idText = shownId > 0
                ? (shownGroup ? "群 " : "QQ ") + shownId
                : (shownGroup ? "群聊" : "QQ");
        drawChip(g, cx, nameY + 28 + 2, idText);
    }

    private void paintDetailsArea(Graphics g, int cardX, int y, int cardW) {
        if (profState == STATE_LOADING) {
            drawStatusCard(g, cardX, y, cardW, "正在获取资料…", true);
            return;
        }
        if (profState == STATE_ERROR) {
            drawStatusCard(g, cardX, y, cardW,
                    profError.length() == 0 ? "拿不到资料" : profError, false);
            return;
        }
        UI.card(g, cardX, y, cardW, detailHeight());
        paintRows(g, cardX, y, cardW, rowLabels, rowValues, rowCount,
                barRow, memberCount, memberMax);
    }

    private int detailHeight() {
        if (profState == STATE_LOADING) {
            return 64;
        }
        if (profState == STATE_ERROR) {
            return statusCardHeight(profError.length() == 0 ? "拿不到资料" : profError,
                    false);
        }
        int hgt = rowCount * ROW_H + (barRow >= 0 ? BAR_EXTRA : 0);
        return hgt < ROW_H ? ROW_H : hgt;
    }

    private void paintRows(Graphics g, int cardX, int cardY, int cardW,
                           String[] labels, String[] values, int rows,
                           int barIndex, int mCount, int mMax) {
        int ry = cardY;
        for (int i = 0; i < rows; i++) {
            int rh = ROW_H + (i == barIndex ? BAR_EXTRA : 0);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            String label = labels[i] == null ? "" : labels[i];
            g.drawString(label, cardX + 16,
                    ry + (ROW_H - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.LEFT);

            g.setFont(UI.F_MED);
            int valueMax = cardW - 32 - UI.F_SMALL.stringWidth(label) - 12;
            String value = fitText(values[i] == null ? "" : values[i],
                    UI.F_MED, valueMax);
            g.setColor(UI.C_TEXT);
            g.drawString(value, cardX + cardW - 16,
                    ry + (ROW_H - UI.F_MED.getHeight()) / 2,
                    Graphics.TOP | Graphics.RIGHT);

            if (i == barIndex) {
                int bx = cardX + 16;
                int bw = cardW - 32;
                int by = ry + ROW_H - 12;
                g.setColor(UI.C_LINE);
                g.fillRoundRect(bx, by, bw, 6, 6, 6);
                int fill = 0;
                if (mMax > 0 && mCount > 0) {
                    long scaled = (long) bw * mCount / mMax;
                    fill = scaled > bw ? bw : (int) scaled;
                }
                if (fill > 0) {
                    g.setColor(UI.C_ACCENT);
                    g.fillRoundRect(bx, by, fill, 6, 6, 6);
                }
            }
            if (i < rows - 1) {
                g.setColor(UI.C_LINE);
                g.drawLine(cardX + 16, ry + rh - 1, cardX + cardW - 16,
                        ry + rh - 1);
            }
            ry += rh;
        }
    }

    // ---------------- 群成员宫格 ----------------

    private int memberCellWidth() {
        return (cardWidth() - 24) / MEMBER_COLS;
    }

    private int memberGridX() {
        int inner = cardWidth() - 24;
        int cw = memberCellWidth();
        return MARGIN + 12 + (inner - cw * MEMBER_COLS) / 2;
    }

    private int memberAvatarD() {
        int d = memberCellWidth() - 16;
        // 360×640 下要给第三行昵称留出空间,否则会被底部按钮裁掉
        int max = w < 400 ? 40 : 48;
        if (d > max) {
            d = max;
        }
        if (d < 32) {
            d = 32;
        }
        return d;
    }

    private int memberCellHeight() {
        return memberAvatarD() + 4 + UI.F_SMALL.getHeight() + 6;
    }

    private int memberCardHeight() {
        if (!shownGroup) {
            return 0;
        }
        if (membersState == STATE_READY) {
            int n = members == null ? 0 : members.size();
            int rows = (n + MEMBER_COLS - 1) / MEMBER_COLS;
            if (rows < 1) {
                rows = 1;
            }
            return MEMBER_HEADER + rows * memberCellHeight() + 6;
        }
        if (membersState == STATE_LOADING || membersState == STATE_ERROR) {
            return MEMBER_HEADER + 34;
        }
        return 0;
    }

    private void paintMemberCard(Graphics g, int cardX, int cardTop, int cardW,
                                 int cardH) {
        UI.card(g, cardX, cardTop, cardW, cardH);
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString("群成员", cardX + 16,
                cardTop + (MEMBER_HEADER - UI.F_MED.getHeight()) / 2,
                Graphics.TOP | Graphics.LEFT);
        if (memberCount > 0) {
            String right = Integer.toString(memberCount) + " 人";
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(right, cardX + cardW - 16,
                    cardTop + (MEMBER_HEADER - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.RIGHT);
        }

        int gridY = cardTop + MEMBER_HEADER;
        if (membersState == STATE_READY) {
            int n = members == null ? 0 : members.size();
            if (n == 0) {
                paintMemberStatus(g, cardX, cardTop, cardW, cardH, "暂无成员资料");
                return;
            }
            int cellW = memberCellWidth();
            int cellH = memberCellHeight();
            int d = memberAvatarD();
            int gridX = memberGridX();
            for (int i = 0; i < n && i < MAX_MEMBERS; i++) {
                GroupMember m = (GroupMember) members.elementAt(i);
                int col = i % MEMBER_COLS;
                int row = i / MEMBER_COLS;
                int cx = gridX + col * cellW + cellW / 2;
                int topY = gridY + row * cellH;
                String name = m.displayName();
                AvatarView.drawRound(g, cx - d / 2, topY, d,
                        UI.nameColor(name), name, m.userId);
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_TEXT);
                g.drawString(fitText(name, UI.F_SMALL, cellW - 4), cx,
                        topY + d + 4, Graphics.TOP | Graphics.HCENTER);
            }
        } else if (membersState == STATE_ERROR) {
            String msg = membersError.length() == 0 ? "群成员暂时不可用"
                    : "群成员读取失败: " + membersError;
            paintMemberStatus(g, cardX, cardTop, cardW, cardH, msg);
        } else {
            paintMemberStatus(g, cardX, cardTop, cardW, cardH, "群成员加载中…");
        }
    }

    private void paintMemberStatus(Graphics g, int cardX, int cardTop, int cardW,
                                   int cardH, String msg) {
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        int areaY = cardTop + MEMBER_HEADER;
        int areaH = cardH - MEMBER_HEADER;
        g.drawString(fitText(msg, UI.F_SMALL, cardW - 32), cardX + cardW / 2,
                areaY + (areaH - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    // ---------------- 群内资料(从群聊打开成员时) ----------------

    private void paintGmCard(Graphics g, int cardX, int y, int cardW) {
        if (gmState == STATE_LOADING) {
            drawStatusCard(g, cardX, y, cardW, "正在获取群内资料…", true);
            return;
        }
        if (gmState == STATE_ERROR) {
            drawStatusCard(g, cardX, y, cardW,
                    gmError.length() == 0 ? "群内资料拿不到" : gmError, false);
            return;
        }
        UI.card(g, cardX, y, cardW, gmCardHeight());
        paintRows(g, cardX, y, cardW, gmLabels, gmValues, gmRowCount,
                -1, 0, 0);
    }

    private int gmCardHeight() {
        if (shownGroup || groupContextId <= 0) {
            return 0;
        }
        if (gmState == STATE_READY) {
            return gmRowCount * ROW_H;
        }
        if (gmState == STATE_LOADING) {
            return 64;
        }
        if (gmState == STATE_ERROR) {
            return statusCardHeight(gmError.length() == 0 ? "群内资料拿不到" : gmError,
                    false);
        }
        return 0;
    }

    // ---------------- 状态卡 ----------------

    private int statusCardHeight(String msg, boolean center) {
        if (center) {
            return 64;
        }
        Vector lines = new Vector();
        UI.wrap(msg, UI.F_SMALL, cardWidth() - 32, lines);
        if (lines.size() == 0) {
            lines.addElement(msg);
        }
        int show = Math.min(lines.size(), 3);
        int ch = 16 + show * (UI.F_SMALL.getHeight() + 4) + 16;
        return ch < 64 ? 64 : ch;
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
        int ch = statusCardHeight(msg, false);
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

    // ---------------- 行数据 ----------------

    private void addRow(String label, String value) {
        if (rowCount >= rowLabels.length) {
            return;
        }
        rowLabels[rowCount] = label;
        rowValues[rowCount] = value == null ? "" : value;
        rowCount++;
    }

    private void addGmRow(String label, String value) {
        if (gmRowCount >= gmLabels.length) {
            return;
        }
        gmLabels[gmRowCount] = label;
        gmValues[gmRowCount] = value == null ? "" : value;
        gmRowCount++;
    }

    private void rebuildGroupRows() {
        rowCount = 0;
        barRow = -1;
        addRow("群号", shownId > 0 ? Long.toString(shownId) : "—");
        addRow("群成员", memberText());
        if (memberMax > 0) {
            barRow = rowCount - 1;
        }
        if (hasGroupRemark) {
            addRow("群备注", groupRemark.length() == 0 ? "未设置" : groupRemark);
        }
        if (hasGroupMemo) {
            addRow("群公告", groupMemo.length() == 0 ? "未设置" : groupMemo);
        }
        if (hasGroupDesc && groupDesc.length() > 0) {
            addRow("群简介", groupDesc);
        }
        if (groupCreateTime > 0) {
            addRow("建群时间", UI.dateText(groupCreateTime));
        }
        if (hasGroupLevel && groupLevel > 0) {
            addRow("群等级", Integer.toString(groupLevel));
        }
        if (hasGroupAllShut) {
            addRow("全员禁言", groupAllShut != 0 ? "已开启" : "未开启");
        }
        if (fileCount >= 0) {
            StringBuffer b = new StringBuffer();
            b.append(fileCount);
            if (fileLimit > 0) {
                b.append(" / ").append(fileLimit);
            }
            b.append(" 个");
            addRow("群文件", b.toString());
        }
    }

    private String memberText() {
        if (memberCount <= 0 && memberMax <= 0) {
            return "—";
        }
        StringBuffer b = new StringBuffer();
        b.append(memberCount);
        if (memberMax > 0) {
            b.append(" / ").append(memberMax);
        }
        b.append(" 人");
        return b.toString();
    }

    private void rebuildUserRows() {
        rowCount = 0;
        barRow = -1;
        addRow("QQ 号", shownId > 0 ? Long.toString(shownId) : "—");
        if (userQid.length() > 0) {
            addRow("QID", userQid);
        }
        if (likeCount >= 0) {
            addRow("名片赞", Integer.toString(likeCount));
        }
        addRow("性别", userSex);
        addRow("年龄", userAge > 0 ? Integer.toString(userAge) : "—");
        addRow("等级", userLevel > 0 ? Integer.toString(userLevel) : "—");
        if (hasVip) {
            addRow("会员", userVipLevel > 0 ? "VIP " + userVipLevel : "VIP");
        }
        if (userSign.length() > 0) {
            addRow("个性签名", userSign);
        }
        if (userStatus.length() > 0) {
            addRow("状态", userStatus);
        }
        if (userRegTime > 0) {
            addRow("注册时间", UI.dateText(userRegTime));
        }
    }

    private void rebuildGmRows() {
        gmRowCount = 0;
        if (gm == null) {
            return;
        }
        addGmRow("群角色", gm.roleLabel());
        if (gm.card.length() > 0) {
            addGmRow("群名片", gm.card);
        }
        if (gm.title.length() > 0) {
            addGmRow("群头衔", gm.title);
        }
        if (gm.level.length() > 0) {
            addGmRow("群等级", gm.level);
        }
        if (gm.joinTime > 0) {
            addGmRow("入群时间", UI.dateText(gm.joinTime));
        }
    }

    public void onSoft1() {
        loadedOnce = false;
        onShow();
    }

    // ---------------- 事件 ----------------

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_PROF) {
            onProfileEvent((Object[]) data);
        } else if (evt == Session.EVT_GROUP_MEMBERS) {
            onGroupMembersEvent((Object[]) data);
        } else if (evt == Session.EVT_GROUP_MEMBER_INFO) {
            onGroupMemberInfoEvent((Object[]) data);
        } else if (evt == Session.EVT_GROUP_FILES) {
            onGroupFilesEvent((Object[]) data);
        } else if (evt == Session.EVT_PROFILE_LIKE) {
            onProfileLikeEvent((Object[]) data);
        }
    }

    private void onProfileEvent(Object[] o) {
        long id = ((Long) o[0]).longValue();
        boolean isGroup = Boolean.TRUE.equals(o[1]);
        Object payload = o[2];
        String err = o[3] == null ? "" : (String) o[3];
        if (id != shownId || isGroup != shownGroup) {
            return;
        }
        if (payload == null) {
            profState = STATE_ERROR;
            profError = err;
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
            memberCount = h.integer("member_count", 0);
            memberMax = h.integer("max_member_count", 0);
            hasGroupRemark = h.has("group_remark");
            groupRemark = h.str("group_remark");
            hasGroupMemo = h.has("group_memo");
            groupMemo = h.str("group_memo");
            hasGroupDesc = h.has("group_description");
            groupDesc = h.str("group_description");
            hasGroupLevel = h.has("group_level");
            groupLevel = h.integer("group_level", 0);
            hasGroupAllShut = h.has("group_all_shut");
            groupAllShut = h.integer("group_all_shut", 0);
            groupCreateTime = h.lng("group_create_time", 0);
            rebuildGroupRows();
        } else {
            String nick = h.str("nickname");
            if (nick.length() > 0) {
                shownName = nick;
            }
            userSex = sexText(h.str("sex"));
            userAge = h.integer("age", 0);
            userLevel = h.integer("qq_level", h.integer("level", 0));
            userQid = h.str("qid");
            userSign = h.str("long_nick");
            userStatus = h.str("customStatusDescInfo");
            if (userStatus.length() == 0) {
                Object cs = h.get("customStatus");
                if (cs != null) {
                    userStatus = Json.str(cs, "wording");
                }
            }
            userRegTime = h.lng("reg_time", 0);
            boolean vip = Boolean.TRUE.equals(h.get("is_vip"))
                    || Boolean.TRUE.equals(h.get("is_qq_vip"));
            userVipLevel = h.integer("vip_level", 0);
            hasVip = vip || userVipLevel > 0;
            rebuildUserRows();
        }
        profState = STATE_READY;
        repaint();
    }

    private void onGroupMembersEvent(Object[] o) {
        long id = ((Long) o[0]).longValue();
        if (!shownGroup || id != shownId) {
            return;
        }
        if (o[1] == null) {
            membersState = STATE_ERROR;
            members = null;
            membersError = o[2] == null ? "" : (String) o[2];
        } else {
            membersState = STATE_READY;
            members = (Vector) o[1];
            membersError = "";
        }
        repaint();
    }

    private void onGroupMemberInfoEvent(Object[] o) {
        long gid = ((Long) o[0]).longValue();
        long uid = ((Long) o[1]).longValue();
        if (shownGroup || groupContextId <= 0 || gid != groupContextId
                || uid != shownId) {
            return;
        }
        Object payload = o[2];
        if (payload == null) {
            gmState = STATE_ERROR;
            gmError = o[3] == null ? "" : (String) o[3];
            gm = null;
            gmRowCount = 0;
            repaint();
            return;
        }
        GroupMember m = GroupMember.fromMap(payload);
        if (m == null) {
            gmState = STATE_ERROR;
            gmError = "群内资料格式不对";
            gm = null;
            gmRowCount = 0;
        } else {
            gmState = STATE_READY;
            gmError = "";
            gm = m;
            rebuildGmRows();
        }
        repaint();
    }

    private void onGroupFilesEvent(Object[] o) {
        long id = ((Long) o[0]).longValue();
        if (!shownGroup || id != shownId) {
            return;
        }
        Object payload = o[1];
        if (payload == null) {
            return;
        }
        int count = Json.integer(payload, "file_count", -1);
        if (count < 0) {
            return;
        }
        fileCount = count;
        fileLimit = Json.integer(payload, "limit_count", -1);
        if (profState == STATE_READY) {
            rebuildGroupRows();
        }
        repaint();
    }

    private void onProfileLikeEvent(Object[] o) {
        long uid = ((Long) o[0]).longValue();
        if (shownGroup || uid != shownId) {
            return;
        }
        Object payload = o[1];
        if (payload == null) {
            return;
        }
        Object vote = Json.get(payload, "voteInfo");
        if (vote == null) {
            return;
        }
        int count = Json.integer(vote, "total_count", -1);
        if (count < 0) {
            return;
        }
        likeCount = count;
        if (profState == STATE_READY) {
            rebuildUserRows();
        }
        repaint();
    }

    // ---------------- 滚动与点击 ----------------

    public void keyPressed(int keyCode) {
        if (hasPopup()) {
            super.keyPressed(keyCode);
            return;
        }
        if (keyCode == -6 || keyCode == -7) {
            super.keyPressed(keyCode);
            return;
        }
        int ga = ui.getGameAction(keyCode);
        if (ga == Canvas.UP) {
            scrollBy(-pageStep());
            return;
        }
        if (ga == Canvas.DOWN) {
            scrollBy(pageStep());
            return;
        }
        super.keyPressed(keyCode);
    }

    private int pageStep() {
        int hgt = viewBottom() - viewTop();
        int step = hgt * 3 / 5;
        return step < 48 ? 48 : step;
    }

    private void scrollBy(int delta) {
        int ns = scrollPx + delta;
        int max = maxScroll();
        if (ns < 0) {
            ns = 0;
        }
        if (ns > max) {
            ns = max;
        }
        if (ns != scrollPx) {
            scrollPx = ns;
            repaint();
        }
    }

    public void pointerPressed(int px, int py) {
        tapMember = -1;
        pressY = -1;
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        if (py < UI.TITLE_H || py >= viewBottom()) {
            super.pointerPressed(px, py);
            return;
        }
        pressY = py;
        pressScroll = scrollPx;
        dragged = false;
        tapMember = memberIndexAt(px, py);
    }

    public void pointerDragged(int px, int py) {
        if (hasPopup()) {
            super.pointerDragged(px, py);
            return;
        }
        if (pressY < 0) {
            return;
        }
        if (Math.abs(py - pressY) > 4) {
            dragged = true;
            tapMember = -1;
        }
        int d = pressY - py;
        int ns = pressScroll + d;
        int max = maxScroll();
        if (ns < 0) {
            ns = 0;
        }
        if (ns > max) {
            ns = max;
        }
        if (ns != scrollPx) {
            scrollPx = ns;
            repaint();
        }
    }

    public void pointerReleased(int px, int py) {
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        if (pressY >= 0) {
            if (!dragged && tapMember >= 0) {
                openMember(tapMember);
            }
            pressY = -1;
            tapMember = -1;
            dragged = false;
        }
    }

    private int memberIndexAt(int px, int py) {
        if (!shownGroup || membersState != STATE_READY || members == null
                || members.size() == 0) {
            return -1;
        }
        int relY = py + scrollPx;
        int cardTop = BASE_Y + heroHeight() + 12;
        int gridY = cardTop + MEMBER_HEADER;
        if (relY < gridY) {
            return -1;
        }
        int cellH = memberCellHeight();
        int row = (relY - gridY) / cellH;
        int cellW = memberCellWidth();
        int gridX = memberGridX();
        if (px < gridX || px >= gridX + cellW * MEMBER_COLS) {
            return -1;
        }
        int col = (px - gridX) / cellW;
        int idx = row * MEMBER_COLS + col;
        if (idx < 0 || idx >= members.size() || idx >= MAX_MEMBERS) {
            return -1;
        }
        return idx;
    }

    private void openMember(int idx) {
        if (members == null || idx < 0 || idx >= members.size()) {
            return;
        }
        GroupMember m = (GroupMember) members.elementAt(idx);
        String groupKey = Friend.key(shownId, Friend.KIND_GROUP);
        ui.push(new ProfileScreen(Friend.key(m.userId, Friend.KIND_PRIVATE),
                groupKey));
    }

    // ---------------- 工具 ----------------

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

        boolean has(String k) {
            Hashtable m = Json.map(root);
            return m != null && m.containsKey(k);
        }

        Object get(String k) {
            return Json.get(root, k);
        }

        String str(String k) {
            return Json.str(root, k);
        }

        int integer(String k, int def) {
            return Json.integer(root, k, def);
        }

        long lng(String k, long def) {
            return Json.lng(root, k, def);
        }
    }
}
