package com.qq.client.ui;

import javax.microedition.lcdui.Graphics;

/** 圆角按钮:primary=true 实心主题色,false 白底描边 */
public class Button extends Widget {

    public String label;
    public boolean enabled = true;
    public boolean primary = true;
    public Runnable action;

    public Button(String label) {
        this.label = label;
    }

    public void paint(Graphics g) {
        if (!enabled) {
            g.setColor(0xC3CDD6);
            g.fillRoundRect(x, y, width, height, 8, 8);
        } else if (primary) {
            UI.fillVGradient(g, x, y, width, height, UI.C_ACCENT, UI.C_ACCENT_D);
            g.setColor(UI.C_ACCENT_D);
            g.drawRoundRect(x, y, width - 1, height - 1, 8, 8);
        } else {
            g.setColor(UI.C_CARD);
            g.fillRoundRect(x, y, width, height, 8, 8);
            g.setColor(UI.C_ACCENT);
            g.drawRoundRect(x, y, width - 1, height - 1, 8, 8);
        }
        g.setFont(UI.F_MED);
        g.setColor(enabled ? (primary ? 0xFFFFFF : UI.C_ACCENT) : 0x8A97A5);
        g.drawString(label, x + width / 2, y + (height - UI.F_MED.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
        if (screen != null && screen.getFocused() == this && enabled) {
            g.setColor(UI.C_TEXT);
            g.drawRoundRect(x - 2, y - 2, width + 3, height + 3, 10, 10);
        }
    }

    public void click() {
        if (enabled && action != null) {
            action.run();
        }
    }

    public boolean handlePointer(int px, int py) {
        if (enabled && pointerHit(px, py)) {
            click();
            return true;
        }
        return false;
    }

    public void keyFired() {
        click();
    }
}
