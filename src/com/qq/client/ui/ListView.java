package com.qq.client.ui;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;

/**
 * 可滚动列表:状态圆点 + 主文字 + 右侧角标(未读数)或次要文字。
 * 支持按键上下选择、触屏点选与拖动滚动。
 */
public class ListView extends Widget {

    public static class Item {
        public String text;
        public String sub;
        public int dotColor = -1;
        public int badge = 0;
        public Object data;

        public Item(String text) {
            this.text = text;
        }

        public Item(String text, String sub, int dotColor, int badge, Object data) {
            this.text = text;
            this.sub = sub;
            this.dotColor = dotColor;
            this.badge = badge;
            this.data = data;
        }
    }

    private final Vector items = new Vector();
    private int sel = -1;
    private int scrollPx = 0;
    private int rowHeight = 34;
    public String emptyText = "暂无数据";
    public Runnable onSelect;

    private int pressY = -1;
    private int pressX = -1;
    private int pressScroll = 0;
    private int pressIdx = -1;
    private boolean dragged = false;

    public void setRowHeight(int h) {
        rowHeight = h;
    }

    public void addItem(String text, String sub, int dot, int badge, Object data) {
        items.addElement(new Item(text, sub, dot, badge, data));
        if (sel < 0) {
            sel = 0;
        }
    }

    public void add(Item it) {
        items.addElement(it);
        if (sel < 0) {
            sel = 0;
        }
    }

    public void clear() {
        items.removeAllElements();
        sel = -1;
        scrollPx = 0;
    }

    public int size() {
        return items.size();
    }

    public Item getSelected() {
        return sel >= 0 && sel < items.size() ? (Item) items.elementAt(sel) : null;
    }

    public int getSelIndex() {
        return sel;
    }

    public void setSelected(int i) {
        if (items.size() == 0) {
            sel = -1;
            return;
        }
        sel = Math.max(0, Math.min(i, items.size() - 1));
        ensureVisible();
    }

    public void moveSel(int d) {
        if (items.size() == 0) {
            return;
        }
        sel = Math.max(0, Math.min(sel + d, items.size() - 1));
        ensureVisible();
        repaint();
    }

    private void ensureVisible() {
        if (sel < 0) {
            return;
        }
        if (sel * rowHeight < scrollPx) {
            scrollPx = sel * rowHeight;
        }
        if ((sel + 1) * rowHeight > scrollPx + height) {
            scrollPx = (sel + 1) * rowHeight - height;
        }
        clampScroll();
    }

    private void clampScroll() {
        int maxS = Math.max(0, items.size() * rowHeight - height);
        scrollPx = Math.max(0, Math.min(scrollPx, maxS));
    }

    public void paint(Graphics g) {
        g.setColor(UI.C_CARD);
        g.fillRoundRect(x, y, width, height, 10, 10);
        g.setColor(UI.C_CARD_BD);
        g.drawRoundRect(x, y, width - 1, height - 1, 10, 10);

        g.clipRect(x + 2, y + 2, width - 4, height - 4);
        if (items.size() == 0) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(emptyText, x + width / 2, y + (height - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
        } else {
            int first = scrollPx / rowHeight;
            int y0 = y + 2 - (scrollPx % rowHeight);
            for (int i = first; i < items.size(); i++) {
                int ry = y0 + (i - first) * rowHeight;
                if (ry >= y + height) {
                    break;
                }
                paintRow(g, (Item) items.elementAt(i), i, ry);
            }
        }
        g.setClip(0, 0, screen.ui.getWidth(), screen.ui.getHeight());

        int total = items.size() * rowHeight;
        if (total > height && height > 20) {
            int barH = Math.max(12, height * height / total);
            int barY = y + (height - barH) * scrollPx / Math.max(1, total - height);
            g.setColor(0xB9C6D2);
            g.fillRoundRect(x + width - 4, barY, 3, barH, 2, 2);
        }
    }

    private void paintRow(Graphics g, Item it, int idx, int ry) {
        if (idx == sel) {
            g.setColor(0xDDEFFB);
            g.fillRect(x + 2, ry, width - 4, rowHeight - 1);
        }
        if (it.dotColor >= 0) {
            g.setColor(it.dotColor);
            g.fillArc(x + 8, ry + (rowHeight - 10) / 2, 10, 10, 0, 360);
        }
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(it.text, x + 26, ry + (rowHeight - UI.F_MED.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);

        g.setFont(UI.F_SMALL);
        if (it.badge > 0) {
            g.setColor(UI.C_RED);
            int bw = Math.max(14, UI.F_SMALL.stringWidth(String.valueOf(it.badge)) + 8);
            g.fillRoundRect(x + width - 10 - bw, ry + (rowHeight - 14) / 2, bw, 14, 7, 7);
            g.setColor(0xFFFFFF);
            g.drawString(String.valueOf(it.badge), x + width - 10 - bw / 2,
                    ry + (rowHeight - UI.F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
        } else if (it.sub != null) {
            g.setColor(UI.C_DIM);
            g.drawString(it.sub, x + width - 10, ry + (rowHeight - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.RIGHT);
        }
        if (idx < items.size() - 1) {
            g.setColor(UI.C_LINE);
            g.drawLine(x + 26, ry + rowHeight - 1, x + width - 6, ry + rowHeight - 1);
        }
    }

    // ---------------- 触屏 ----------------

    /** 当前坐标命中的有效行；边框、列表外和末行下方都返回 -1。 */
    private int rowAt(int px, int py) {
        if (!pointerHit(px, py)) {
            return -1;
        }
        int rel = py - (y + 2) + scrollPx;
        if (rel < 0) {
            return -1;
        }
        int idx = rel / rowHeight;
        if (idx < 0 || idx >= items.size()) {
            return -1;
        }
        int rowTop = y + 2 - scrollPx + idx * rowHeight;
        if (py < rowTop || py >= rowTop + rowHeight) {
            return -1;
        }
        return idx;
    }

    public boolean handlePointer(int px, int py) {
        if (!pointerHit(px, py)) {
            return false;
        }
        pressY = py;
        pressX = px;
        pressScroll = scrollPx;
        pressIdx = -1;
        dragged = false;
        int idx = rowAt(px, py);
        if (idx >= 0) {
            pressIdx = idx;
            sel = idx;
            if (screen != null) {
                screen.setFocus(this);
            }
        }
        repaint();
        return true;
    }

    public void drag(int px, int py) {
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -4 || d > 4 || Math.abs(px - pressX) > 4
                || !pointerHit(px, py)) {
            dragged = true;
        }
        if (dragged) {
            scrollPx = pressScroll + d;
            clampScroll();
            repaint();
        }
    }

    public void release(int px, int py) {
        if (pressY >= 0 && !dragged && pressIdx >= 0 && pressIdx == sel
                && rowAt(px, py) == pressIdx && onSelect != null) {
            onSelect.run();
        }
        pressY = -1;
        pressIdx = -1;
    }

    public void keyFired() {
        if (onSelect != null) {
            onSelect.run();
        }
    }
}
