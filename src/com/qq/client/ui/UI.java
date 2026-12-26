package com.qq.client.ui;

import java.util.Calendar;
import java.util.Date;
import java.util.Vector;

import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;

import com.qq.client.model.Presence;

/**
 * 主题与绘图工具(现代浅色风格):
 * 白色标题栏 / 卡片列表 / 底部五标签导航 / 矢量小图标 / 彩色头像与角标。
 */
public final class UI {

    public static final int TITLE_H = 30;
    public static final int NAV_H = 54;

    // ---------- 配色 ----------
    public static final int C_BG       = 0xF2F5F9;
    public static final int C_CARD     = 0xFFFFFF;
    public static final int C_CARD_BD  = 0xE4EAF1;
    public static final int C_TEXT     = 0x1E2A36;
    public static final int C_DIM      = 0x8B98A6;
    public static final int C_ACCENT   = 0x12B4F5;
    public static final int C_ACCENT_D = 0x0A87C4;
    public static final int C_LINE     = 0xEEF2F7;
    public static final int C_RED      = 0xEF4B4B;
    public static final int C_ONLINE   = 0x2EC26C;
    public static final int C_BUSY     = 0xFF9500;
    public static final int C_AWAY     = 0xF5C518;
    public static final int C_OFF      = 0xBCC7D3;
    public static final int C_QQ       = 0x8E6FE8;
    public static final int C_NAV      = 0xFFFFFF;
    public static final int C_SEL_BG   = 0xE8F6FE;
    /** 置顶会话行的轻微加深底色 */
    public static final int C_PIN_BG   = 0xEDF2F7;

    // 兼容旧引用
    public static final int C_TITLE1   = 0x1FB6F0;
    public static final int C_TITLE2   = 0x0B87C8;
    public static final int C_TITLE_FG = 0x1E2A36;
    public static final int C_BUBBLE_ME      = 0xD5F0FF;
    public static final int C_BUBBLE_ME_BD   = 0xA6DDF6;
    public static final int C_BUBBLE_OTHER      = 0xFFFFFF;
    public static final int C_BUBBLE_OTHER_BD   = 0xE4EAF1;
    /** 发送失败描边 / 错误提示 */
    public static final int C_ERR      = 0xE04A4A;
    public static final int C_WARN     = 0xF0A030;

    // ---------- 字体 ----------
    public static final Font F_TITLE   = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_MEDIUM);
    public static final Font F_LARGE   = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_LARGE);
    public static final Font F_MED     = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_MEDIUM);
    public static final Font F_SMALL   = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_PLAIN, Font.SIZE_SMALL);
    public static final Font F_SMALL_B = Font.getFont(Font.FACE_SYSTEM, Font.STYLE_BOLD, Font.SIZE_SMALL);

    private UI() {
    }

    // ---------- 基础绘制 ----------

    public static void fillVGradient(Graphics g, int x, int y, int w, int h, int top, int bottom) {
        int r1 = (top >> 16) & 0xFF, g1 = (top >> 8) & 0xFF, b1 = top & 0xFF;
        int r2 = (bottom >> 16) & 0xFF, g2 = (bottom >> 8) & 0xFF, b2 = bottom & 0xFF;
        for (int i = 0; i < h; i++) {
            int r = r1 + (r2 - r1) * i / h;
            int gg = g1 + (g2 - g1) * i / h;
            int b = b1 + (b2 - b1) * i / h;
            g.setColor((r << 16) | (gg << 8) | b);
            g.drawLine(x, y + i, x + w - 1, y + i);
        }
    }

    /** 白色标题栏:左标题、可选返回箭头、右侧小字 */
    public static void drawHeader(Graphics g, int w, String title, boolean back, String rightText) {
        g.setColor(C_CARD);
        g.fillRect(0, 0, w, TITLE_H);
        g.setColor(C_LINE);
        g.drawLine(0, TITLE_H - 1, w - 1, TITLE_H - 1);
        int tx = 16;
        if (back) {
            g.setColor(C_TEXT);
            g.fillTriangle(16, TITLE_H / 2, 26, TITLE_H / 2 - 8, 26, TITLE_H / 2 + 8);
            tx = 40;
        }
        g.setFont(F_TITLE);
        g.setColor(C_TEXT);
        g.drawString(title, tx, (TITLE_H - F_TITLE.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
        if (rightText != null) {
            g.setFont(F_SMALL);
            g.setColor(C_DIM);
            g.drawString(rightText, w - 14, (TITLE_H - F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.RIGHT);
        }
    }

    /** 兼容旧调用:无返回箭头的标题栏 */
    public static void drawTitle(Graphics g, int w, String title, String rightText) {
        drawHeader(g, w, title, false, rightText);
    }

    public static void drawBackArrow(Graphics g) {
        g.setColor(C_TEXT);
        g.fillTriangle(16, TITLE_H / 2, 26, TITLE_H / 2 - 8, 26, TITLE_H / 2 + 8);
    }

    /** 底部软键提示条(仅用于二级页面) */
    public static void drawSoftbar(Graphics g, int w, int h, String left, String right) {
        int y = h - 22;
        g.setColor(C_CARD);
        g.fillRect(0, y, w, 22);
        g.setColor(C_LINE);
        g.drawLine(0, y, w, y);
        g.setFont(F_SMALL);
        g.setColor(C_DIM);
        if (left != null) {
            g.drawString(left, 12, y + (22 - F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
        }
        if (right != null) {
            g.drawString(right, w - 12, y + (22 - F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.RIGHT);
        }
    }

    /** 白底圆角卡片 */
    public static void card(Graphics g, int x, int y, int w, int h) {
        g.setColor(C_CARD);
        g.fillRoundRect(x, y, w, h, 12, 12);
        g.setColor(C_CARD_BD);
        g.drawRoundRect(x, y, w - 1, h - 1, 12, 12);
    }

    /** 主题色实心胶囊按钮 */
    public static void pill(Graphics g, int x, int y, int w, int h, String label) {
        fillVGradient(g, x, y, w, h, C_ACCENT, C_ACCENT_D);
        g.setColor(C_ACCENT_D);
        g.drawRoundRect(x, y, w - 1, h - 1, h, h);
        g.setFont(F_SMALL);
        g.setColor(0xFFFFFF);
        g.drawString(label, x + w / 2, y + (h - F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
    }

    /** 描边胶囊按钮(次要操作) */
    public static void pillOutlined(Graphics g, int x, int y, int w, int h, String label) {
        g.setColor(C_CARD);
        g.fillRoundRect(x, y, w, h, h, h);
        g.setColor(C_ACCENT);
        g.drawRoundRect(x, y, w - 1, h - 1, h, h);
        g.setFont(F_SMALL);
        g.setColor(C_ACCENT);
        g.drawString(label, x + w / 2, y + (h - F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
    }

    /** 彩色头像 + 账号首字(默认圆形) */
    public static void drawAvatar(Graphics g, int x, int y, int d, int color, String name) {
        drawAvatar(g, x, y, d, color, name, true);
    }

    /** 彩色头像:群聊/默认圆形,私聊方形 */
    public static void drawAvatar(Graphics g, int x, int y, int d, int color, String name, boolean round) {
        g.setColor(color);
        if (round) {
            g.fillArc(x, y, d, d, 0, 360);
        } else {
            g.fillRect(x, y, d, d);
        }
        String letter = name == null || name.length() == 0 ? "?" : name.substring(0, 1);
        g.setFont(F_SMALL_B);
        g.setColor(0xFFFFFF);
        g.drawString(letter, x + d / 2, y + (d - F_SMALL_B.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
    }

    /** 红色未读角标(pill),右边缘对齐 rightX */
    public static void drawBadge(Graphics g, int rightX, int topY, int count) {
        if (count <= 0) {
            return;
        }
        String s = count > 99 ? "99+" : String.valueOf(count);
        g.setFont(F_SMALL);
        int tw = F_SMALL.stringWidth(s);
        int bw = tw + 10;
        int bh = 15;
        int bx = rightX - bw;
        g.setColor(C_RED);
        g.fillRoundRect(bx, topY, bw, bh, bh, bh);
        g.setColor(0xFFFFFF);
        g.drawString(s, bx + bw / 2, topY + (bh - F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
    }

    /** 右向箭头(列表可点提示) */
    public static void drawChevron(Graphics g, int x, int y, int color) {
        g.setColor(color);
        g.drawLine(x, y, x + 4, y + 4);
        g.drawLine(x + 4, y + 4, x, y + 8);
    }

    /** 底部导航矢量图标:0=消息 1=好友 2=群 3=空间 4=我的 */
    public static void drawNavIcon(Graphics g, int index, int cx, int cy, int color) {
        g.setColor(color);
        if (index == 0) {
            g.fillRoundRect(cx - 9, cy - 9, 18, 13, 6, 6);
            g.fillTriangle(cx - 3, cy + 3, cx + 3, cy + 3, cx - 2, cy + 8);
        } else if (index == 1) {
            g.fillArc(cx - 6, cy - 10, 9, 9, 0, 360);
            g.fillArc(cx - 2, cy - 10, 7, 7, 0, 360);
            g.fillRoundRect(cx - 11, cy - 1, 14, 10, 7, 7);
            g.fillRoundRect(cx - 1, cy + 1, 12, 8, 6, 6);
        } else if (index == 2) {
            // 群:三个圆点围成一圈
            g.fillArc(cx - 3, cy - 11, 6, 6, 0, 360);
            g.fillArc(cx - 11, cy - 2, 6, 6, 0, 360);
            g.fillArc(cx + 5, cy - 2, 6, 6, 0, 360);
            g.fillRoundRect(cx - 8, cy + 5, 16, 6, 3, 3);
        } else if (index == 3) {
            // 空间:行星 + 环
            g.drawArc(cx - 11, cy - 6, 22, 12, 0, 360);
            g.fillArc(cx - 6, cy - 8, 12, 12, 0, 360);
            g.drawLine(cx - 11, cy + 5, cx + 11, cy - 5);
        } else {
            g.fillArc(cx - 7, cy - 11, 14, 14, 0, 360);
            g.fillRoundRect(cx - 11, cy + 4, 22, 12, 10, 10);
        }
    }

    // ---------- 文本 ----------

    /** 按最大宽度逐字换行 */
    public static void wrap(String s, Font f, int maxW, Vector out) {
        if (s == null) {
            s = "";
        }
        StringBuffer cur = new StringBuffer();
        int start = 0;
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\n') {
                out.addElement(cur.toString());
                cur.setLength(0);
                start = i + 1;
                i++;
                continue;
            }
            if (f.substringWidth(s, start, i - start + 1) > maxW) {
                out.addElement(cur.toString());
                cur.setLength(0);
                start = i;
            }
            cur.append(c);
            i++;
        }
        if (cur.length() > 0 || s.length() == 0) {
            out.addElement(cur.toString());
        }
    }

    /** 截断字符串到 max 个字符,尾部加 ... */
    public static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s;
        int nl = t.indexOf('\n');
        if (nl >= 0) {
            t = t.substring(0, nl) + " ...";
        }
        if (t.length() > max) {
            t = t.substring(0, max) + "...";
        }
        return t;
    }

    /** 会话列表时间:今天 HH:mm,今年 MM-dd,更早显示年份 */
    public static String timeShort(long t) {
        if (t <= 0) {
            return "";
        }
        Calendar now = Calendar.getInstance();
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(t * 1000L));
        int h = c.get(Calendar.HOUR_OF_DAY);
        int m = c.get(Calendar.MINUTE);
        StringBuffer b = new StringBuffer();
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR)
                && now.get(Calendar.MONTH) == c.get(Calendar.MONTH)
                && now.get(Calendar.DAY_OF_MONTH) == c.get(Calendar.DAY_OF_MONTH)) {
            if (h < 10) {
                b.append('0');
            }
            b.append(h).append(':');
            if (m < 10) {
                b.append('0');
            }
            b.append(m);
            return b.toString();
        }
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR)) {
            int mo = c.get(Calendar.MONTH) + 1;
            int d = c.get(Calendar.DAY_OF_MONTH);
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
        return String.valueOf(c.get(Calendar.YEAR));
    }

    /** 完整日期 yyyy-MM-dd */
    public static String dateText(long t) {
        if (t <= 0) {
            return "未知";
        }
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(t * 1000L));
        int y = c.get(Calendar.YEAR);
        int mo = c.get(Calendar.MONTH) + 1;
        int d = c.get(Calendar.DAY_OF_MONTH);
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

    // ---------- 状态 ----------

    public static int statusColor(int st) {
        if (st == Presence.ONLINE) {
            return C_ONLINE;
        }
        if (st == Presence.BUSY) {
            return C_BUSY;
        }
        if (st == Presence.AWAY) {
            return C_AWAY;
        }
        if (st == Presence.UNKNOWN) {
            return C_ACCENT;
        }
        return C_OFF;
    }

    /**
     * 按名字取一个稳定的头像底色。
     *
     * OneBot 的好友列表没有在线状态(只有 user_id/nickname/remark),
     * 所以头像颜色不能再由"在线/忙碌/离开"决定 —— 改成由名字散列,
     * 同一个人每次进来颜色都一样,列表也不会一片灰。
     */
    public static int nameColor(String name) {
        if (name == null || name.length() == 0) {
            return C_OFF;
        }
        int h = 0;
        for (int i = 0; i < name.length(); i++) {
            h = h * 31 + name.charAt(i);
        }
        int[] palette = { 0x12B4F5, 0x2EC26C, 0x8E6FE8, 0xFF9500, 0xEC6C9E, 0x18B5A6 };
        int idx = h % palette.length;
        if (idx < 0) {
            idx = -idx;
        }
        return palette[idx];
    }

    /** 自绘企鹅 Logo */
    public static void drawPenguin(Graphics g, int x, int y, int s) {
        g.setColor(0x232A33);
        g.fillRoundRect(x, y + s / 6, s, s - s / 6, s / 2, s / 2);
        g.setColor(0xFFFFFF);
        g.fillRoundRect(x + s / 5, y + s / 3, s * 3 / 5, s / 2, s / 4, s / 4);
        g.setColor(0xFFFFFF);
        g.fillArc(x + s / 5, y + s / 8, s / 5, s / 5, 0, 360);
        g.fillArc(x + s * 3 / 5, y + s / 8, s / 5, s / 5, 0, 360);
        g.setColor(0x232A33);
        g.fillArc(x + s / 5 + s / 12, y + s / 8 + s / 12, s / 10, s / 10, 0, 360);
        g.fillArc(x + s * 3 / 5 + s / 12, y + s / 8 + s / 12, s / 10, s / 10, 0, 360);
        g.setColor(0xFF9500);
        g.fillTriangle(x + s / 2 - s / 10, y + s / 4, x + s / 2 + s / 10, y + s / 4, x + s / 2, y + s / 3);
        g.setColor(C_RED);
        g.fillRoundRect(x + s / 4, y + s / 2 - s / 16, s / 2, s / 8, s / 16, s / 16);
        g.setColor(0xFF9500);
        g.fillRoundRect(x + s / 4, y + s - s / 8, s / 6, s / 8, s / 16, s / 16);
        g.fillRoundRect(x + s / 2 + s / 12, y + s - s / 8, s / 6, s / 8, s / 16, s / 16);
    }
}
