package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.model.ForwardEntry;
import com.qq.client.net.ImageLoader;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 合并转发内容:只读的聊天记录页,每条显示头像、名称、时间和正文。 */
public class ForwardViewScreen extends Screen {

    private final Vector entries;
    private final Vector wrapped = new Vector();
    private int[] rowH;
    private int totalH;
    private int areaY;
    private int areaH;
    private int scrollPx;
    private int pressY = -1;
    private int pressScroll;
    private boolean dragging;

    public ForwardViewScreen(Vector entries, String title) {
        this.entries = entries;
        this.title = title == null || title.length() == 0 ? "聊天记录" : title;
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        areaY = UI.TITLE_H + 4;
        areaH = h - areaY - 4;
        layout();
        preloadAvatars();
    }

    private void layout() {
        int n = entries == null ? 0 : entries.size();
        rowH = new int[n];
        int lh = UI.F_MED.getHeight() + 2;
        totalH = 0;
        for (int i = 0; i < n; i++) {
            ForwardEntry e = (ForwardEntry) entries.elementAt(i);
            Vector wl = new Vector();
            UI.wrap(e.text, UI.F_MED, w - 64, wl);
            wrapped.addElement(wl);
            int bubbleH = Math.max(24, wl.size() * lh + 8);
            rowH[i] = UI.F_SMALL.getHeight() + 2 + bubbleH + 8;
            totalH += rowH[i];
        }
    }

    private void preloadAvatars() {
        if (entries == null) {
            return;
        }
        for (int i = 0; i < entries.size(); i++) {
            ForwardEntry e = (ForwardEntry) entries.elementAt(i);
            if (e.userId <= 0) {
                continue;
            }
            String url = ImageLoader.qqAvatar(e.userId);
            if (ImageLoader.cached(url) == null
                    && !ImageLoader.isFailed(url) && !ImageLoader.isLoading(url)) {
                ImageLoader.load(url, new ImageLoader.Listener() {
                    public void imageLoaded(String u, Image img) {
                        postRepaint();
                    }
                });
            }
        }
    }

    private void postRepaint() {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    repaint();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private int maxScroll() {
        int max = totalH - areaH;
        return max > 0 ? max : 0;
    }

    private void clampScroll() {
        int max = maxScroll();
        if (scrollPx < 0) {
            scrollPx = 0;
        } else if (scrollPx > max) {
            scrollPx = max;
        }
    }

    public void paint(Graphics g) {
        UI.drawHeader(g, w, title, ui.canGoBack(), "只读");
        g.setColor(UI.C_BG);
        g.fillRect(0, areaY, w, areaH);
        g.clipRect(0, areaY, w, areaH);
        int lh = UI.F_MED.getHeight() + 2;
        int y = areaY - scrollPx;
        for (int i = 0; i < entries.size(); i++) {
            int rh = rowH[i];
            if (y + rh < areaY) {
                y += rh;
                continue;
            }
            if (y > areaY + areaH) {
                break;
            }
            ForwardEntry e = (ForwardEntry) entries.elementAt(i);
            AvatarView.draw(g, 8, y + 2, 28, UI.nameColor(e.name), e.name, e.userId);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(UI.cut(e.name, 12), 42, y + 1, Graphics.TOP | Graphics.LEFT);
            String t = UI.timeShort(e.time);
            if (t.length() > 0) {
                g.drawString(t, w - 8, y + 1, Graphics.TOP | Graphics.RIGHT);
            }
            int bubbleY = y + UI.F_SMALL.getHeight() + 2;
            int bw = w - 52;
            Vector wl = (Vector) wrapped.elementAt(i);
            int bh = Math.max(24, wl.size() * lh + 8);
            g.setColor(UI.C_BUBBLE_OTHER);
            g.fillRoundRect(42, bubbleY, bw, bh, 8, 8);
            g.setColor(UI.C_LINE);
            g.drawRoundRect(42, bubbleY, bw - 1, bh - 1, 8, 8);
            g.setFont(UI.F_MED);
            g.setColor(UI.C_TEXT);
            for (int j = 0; j < wl.size(); j++) {
                g.drawString((String) wl.elementAt(j), 48, bubbleY + 4 + j * lh,
                        Graphics.TOP | Graphics.LEFT);
            }
            y += rh;
        }
        g.setClip(0, 0, w, h);
        int max = maxScroll();
        if (max > 0) {
            int barH = Math.max(12, areaH * areaH / totalH);
            int barY = areaY + (areaH - barH) * scrollPx / max;
            g.setColor(UI.C_LINE);
            g.fillRect(w - 4, barY, 2, barH);
        }
    }

    public void pointerPressed(int px, int py) {
        if (py < UI.TITLE_H && px < 30) {
            ui.back();
            return;
        }
        if (py >= areaY) {
            pressY = py;
            pressScroll = scrollPx;
            dragging = false;
        }
    }

    public void pointerDragged(int px, int py) {
        if (pressY < 0) {
            return;
        }
        int dy = py - pressY;
        if (dy > 6 || dy < -6) {
            dragging = true;
        }
        if (dragging) {
            scrollPx = pressScroll - dy;
            clampScroll();
            repaint();
        }
    }

    public void pointerReleased(int px, int py) {
        pressY = -1;
        dragging = false;
    }
}
