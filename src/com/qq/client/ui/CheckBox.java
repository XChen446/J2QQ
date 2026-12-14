package com.qq.client.ui;

import javax.microedition.lcdui.Graphics;

/** 复选开关(如"记住密码") */
public class CheckBox extends Widget {

    public String label;
    public boolean checked = false;

    public CheckBox(String label) {
        this.label = label;
    }

    public void paint(Graphics g) {
        int box = 14;
        int by = y + (height - box) / 2;
        g.setColor(UI.C_CARD);
        g.fillRoundRect(x, by, box, box, 3, 3);
        g.setColor(UI.C_CARD_BD);
        g.drawRoundRect(x, by, box - 1, box - 1, 3, 3);
        if (checked) {
            UI.fillVGradient(g, x + 2, by + 2, box - 4, box - 4, UI.C_ACCENT, UI.C_ACCENT_D);
            g.setColor(0xFFFFFF);
            g.drawLine(x + 4, by + 8, x + 6, by + 10);
            g.drawLine(x + 6, by + 10, x + 10, by + 4);
        }
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_TEXT);
        g.drawString(label, x + box + 6, y + (height - UI.F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
        if (screen != null && screen.getFocused() == this) {
            g.setColor(UI.C_ACCENT);
            g.drawRoundRect(x - 2, y - 2, width + 3, height + 3, 6, 6);
        }
    }

    public void toggle() {
        checked = !checked;
    }

    public boolean handlePointer(int px, int py) {
        if (pointerHit(px, py)) {
            toggle();
            repaint();
            return true;
        }
        return false;
    }

    public void keyFired() {
        toggle();
        repaint();
    }
}
