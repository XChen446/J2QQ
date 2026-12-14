package com.qq.client.ui;

import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;

/** 静态文本;align:0 左对齐,1 居中,2 右对齐 */
public class Label extends Widget {

    public String text;
    public int color = UI.C_TEXT;
    public Font font = UI.F_MED;
    public int align = 0;

    public Label(String text) {
        this.text = text == null ? "" : text;
    }

    public Label(String text, Font font, int color) {
        this.text = text == null ? "" : text;
        this.font = font;
        this.color = color;
    }

    public void setText(String t) {
        text = t == null ? "" : t;
    }

    public void paint(Graphics g) {
        g.setFont(font);
        g.setColor(color);
        int ty = y + (height - font.getHeight()) / 2;
        if (align == 1) {
            g.drawString(text, x + width / 2, ty, Graphics.TOP | Graphics.HCENTER);
        } else if (align == 2) {
            g.drawString(text, x + width, ty, Graphics.TOP | Graphics.RIGHT);
        } else {
            g.drawString(text, x, ty, Graphics.TOP | Graphics.LEFT);
        }
    }
}
