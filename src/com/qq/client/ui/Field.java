package com.qq.client.ui;

import javax.microedition.lcdui.Graphics;

/**
 * 自绘文本输入框:标签 + 值 + 密码掩码 + 光标闪烁。
 * 触屏点按弹出虚拟键盘;带键盘手机按确定键弹出系统 TextBox(可用输入法)。
 */
public class Field extends Widget {

    public String label;
    public String value = "";
    public boolean secret = false;
    public boolean numeric = false;
    public boolean showLabel = true;
    public int maxLen = 32;
    /** 按确定键时是否弹系统文本框(聊天输入框设为 false,确定键直接发送) */
    public boolean openNativeOnFire = true;
    /** 回车动作(如聊天发送) */
    public Runnable onEnter;

    private int cursor = 0;

    public Field(String label) {
        this.label = label;
    }

    public void paint(Graphics g) {
        g.setColor(UI.C_CARD);
        g.fillRect(x, y, width, height);

        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        int tx = x + 8;
        if (showLabel) {
            g.drawString(label, x + 8, y + (height - UI.F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
            tx = x + 48;
        }

        g.setFont(UI.F_MED);
        boolean focus = screen != null && screen.getFocused() == this;
        String shown = secret ? mask(value) : value;
        int tw = x + width - 10 - tx;
        String disp = shown;
        while (disp.length() > 0 && UI.F_MED.stringWidth(disp) > tw - 4) {
            disp = disp.substring(1);
        }
        if (value.length() == 0) {
            g.setColor(UI.C_DIM);
            g.drawString("点击输入", tx, y + (height - UI.F_MED.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
        } else {
            g.setColor(UI.C_TEXT);
            g.drawString(disp, tx, y + (height - UI.F_MED.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
        }
        if (focus) {
            g.setColor(UI.C_ACCENT);
            g.drawLine(x + 4, y + height - 1, x + width - 5, y + height - 1);
            if (!secret && value.length() > 0 && screen != null && screen.ui.blink) {
                int cpos = Math.min(cursor, value.length());
                int cx = tx + UI.F_MED.stringWidth(value.substring(0, cpos));
                if (cx <= x + width - 6) {
                    g.setColor(UI.C_TEXT);
                    g.drawLine(cx, y + 7, cx, y + height - 8);
                }
            }
        }
    }

    private String mask(String v) {
        StringBuffer b = new StringBuffer();
        for (int i = 0; i < v.length(); i++) {
            b.append('*');
        }
        return b.toString();
    }

    // ---------------- 编辑 ----------------

    public void insertChar(char c) {
        if (value.length() >= maxLen) {
            return;
        }
        if (numeric && !(c >= '0' && c <= '9')) {
            return;
        }
        if (c == '\n') {
            enter();
            return;
        }
        if (c < ' ') {
            return;
        }
        cursor = Math.min(cursor, value.length());
        value = value.substring(0, cursor) + c + value.substring(cursor);
        cursor++;
        repaint();
    }

    public void insert(String s) {
        if (s == null) {
            return;
        }
        for (int i = 0; i < s.length(); i++) {
            insertChar(s.charAt(i));
        }
    }

    public void backspace() {
        if (cursor > 0) {
            value = value.substring(0, cursor - 1) + value.substring(cursor);
            cursor--;
            repaint();
        }
    }

    public void setValue(String v) {
        value = v == null ? "" : v;
        if (value.length() > maxLen) {
            value = value.substring(0, maxLen);
        }
        cursor = value.length();
    }

    public String getValue() {
        return value;
    }

    public String trimValue() {
        return value.trim();
    }

    public void clear() {
        value = "";
        cursor = 0;
    }

    public void enter() {
        if (onEnter != null) {
            onEnter.run();
        }
    }

    /** 返回 true 表示已消费点击 */
    public boolean handlePointer(int px, int py) {
        return pointerHit(px, py);
    }
}
