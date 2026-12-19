package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.model.ForwardEntry;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.EventParser;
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
    private int pressCardRow = -1;
    private int pressCardSlot = -1;
    private boolean dragging;
    private boolean loadingCard;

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
            if (e.text != null && e.text.length() > 0) {
                UI.wrap(e.text, UI.F_MED, w - 64, wl);
            }
            wrapped.addElement(wl);
            int bubbleH = wl.size() > 0 ? Math.max(24, wl.size() * lh + 8) : 0;
            int nestedH = nestedCount(e) * 48;
            rowH[i] = UI.F_SMALL.getHeight() + 2 + bubbleH
                    + (nestedH > 0 ? 4 + nestedH : 0) + 8;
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
            int contentY = y + UI.F_SMALL.getHeight() + 2;
            int bw = w - 52;
            Vector wl = (Vector) wrapped.elementAt(i);
            if (wl.size() > 0) {
                int bh = Math.max(24, wl.size() * lh + 8);
                g.setColor(UI.C_BUBBLE_OTHER);
                g.fillRoundRect(42, contentY, bw, bh, 8, 8);
                g.setColor(UI.C_LINE);
                g.drawRoundRect(42, contentY, bw - 1, bh - 1, 8, 8);
                g.setFont(UI.F_MED);
                g.setColor(UI.C_TEXT);
                for (int j = 0; j < wl.size(); j++) {
                    g.drawString((String) wl.elementAt(j), 48, contentY + 4 + j * lh,
                            Graphics.TOP | Graphics.LEFT);
                }
                contentY += bh + 4;
            }
            int cards = nestedCount(e);
            for (int slot = 0; slot < cards; slot++) {
                int cardY = contentY + slot * 48;
                g.setColor(0xE8F0F7);
                g.fillRoundRect(42, cardY, bw, 44, 6, 6);
                g.setColor(UI.C_ACCENT);
                g.drawRoundRect(42, cardY, bw - 1, 43, 6, 6);
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_TEXT);
                g.drawString(UI.cut(nestedTitleAt(e, slot), 18), 50, cardY + 6,
                        Graphics.TOP | Graphics.LEFT);
                g.setColor(UI.C_DIM);
                g.drawString(UI.cut(nestedSummaryAt(e, slot), 22), 50, cardY + 24,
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

    private static boolean hasInlineNested(ForwardEntry e) {
        return e.nested != null && e.nested.size() > 0;
    }

    private static boolean hasResourceCard(ForwardEntry e) {
        return (e.nestedCardId != null && e.nestedCardId.length() > 0)
                || e.nestedCardTitle.length() > 0;
    }

    private static int nestedCount(ForwardEntry e) {
        int n = 0;
        if (hasInlineNested(e)) {
            n++;
        }
        if (hasResourceCard(e)) {
            n++;
        }
        return n;
    }

    private static String nestedTitleAt(ForwardEntry e, int slot) {
        if (hasInlineNested(e) && slot == 0) {
            return e.nestedTitle;
        }
        return e.nestedCardTitle;
    }

    private static String nestedSummaryAt(ForwardEntry e, int slot) {
        if (hasInlineNested(e) && slot == 0) {
            return "点击查看 " + e.nested.size() + " 条";
        }
        return e.nestedCardSummary.length() > 0 ? e.nestedCardSummary : "点击查看";
    }

    private void openForwardCard(ForwardEntry entry) {
        if (loadingCard) {
            return;
        }
        if (entry.nestedCardId == null || entry.nestedCardId.length() == 0) {
            ui.alert("协议端没有提供这段聊天记录的可展开内容");
            return;
        }
        loadingCard = true;
        session.requestForwardMsg(entry.nestedCardId, new Api.Result() {
            public void onResult(Object data, final boolean ok, final String message) {
                try {
                    ui.getMidlet().getDisplay().callSerially(new Runnable() {
                        public void run() {
                            loadingCard = false;
                            if (ui == null || ui.getCurrent() != ForwardViewScreen.this) {
                                return;
                            }
                            if (!ok) {
                                ui.alert("读取聊天记录失败: "
                                        + (message == null ? "" : message));
                                return;
                            }
                            final Vector nested =
                                    EventParser.forwardEntries(data, 50);
                            if (nested.size() == 0) {
                                ui.alert("聊天记录为空");
                                return;
                            }
                            ui.push(new ForwardViewScreen(nested,
                                    EventParser.forwardTitle(data, 50)));
                        }
                    });
                } catch (Throwable ignored) {
                    loadingCard = false;
                }
            }
        });
    }

    private int nestedCardTop(int index, int slot) {
        int y = areaY - scrollPx;
        for (int i = 0; i < index; i++) {
            y += rowH[i];
        }
        Vector wl = (Vector) wrapped.elementAt(index);
        int contentY = y + UI.F_SMALL.getHeight() + 2;
        if (wl.size() > 0) {
            contentY += Math.max(24, wl.size() * (UI.F_MED.getHeight() + 2) + 8) + 4;
        }
        return contentY + slot * 48;
    }

    private int hitNestedSlot(int index, int px, int py) {
        if (index < 0 || index >= entries.size()) {
            return -1;
        }
        ForwardEntry e = (ForwardEntry) entries.elementAt(index);
        int cards = nestedCount(e);
        if (cards == 0 || px < 42 || px > w - 10) {
            return -1;
        }
        for (int slot = 0; slot < cards; slot++) {
            int top = nestedCardTop(index, slot);
            if (py >= top && py < top + 44) {
                return slot;
            }
        }
        return -1;
    }

    public void pointerPressed(int px, int py) {
        if (py < UI.TITLE_H && px < 30) {
            ui.back();
            return;
        }
        if (py >= areaY) {
            pressY = py;
            pressScroll = scrollPx;
            pressCardRow = -1;
            pressCardSlot = -1;
            dragging = false;
            int y = areaY - scrollPx;
            for (int i = 0; i < entries.size(); i++) {
                if (py >= y && py < y + rowH[i]) {
                    int slot = hitNestedSlot(i, px, py);
                    if (slot >= 0) {
                        pressCardRow = i;
                        pressCardSlot = slot;
                    }
                    break;
                }
                y += rowH[i];
            }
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
        boolean drag = dragging;
        int cardRow = pressCardRow;
        int cardSlot = pressCardSlot;
        pressY = -1;
        pressCardRow = -1;
        pressCardSlot = -1;
        dragging = false;
        if (drag || cardRow < 0 || cardSlot < 0
                || hitNestedSlot(cardRow, px, py) != cardSlot) {
            return;
        }
        ForwardEntry e = (ForwardEntry) entries.elementAt(cardRow);
        if (hasInlineNested(e) && cardSlot == 0) {
            ui.push(new ForwardViewScreen(e.nested, e.nestedTitle));
        } else {
            openForwardCard(e);
        }
    }
}
