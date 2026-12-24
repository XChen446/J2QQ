package com.qq.client.ui.screens;

import java.util.Calendar;
import java.util.Date;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.Session;
import com.qq.client.model.QzonePost;
import com.qq.client.model.QzonePostPage;
import com.qq.client.model.QzoneProfile;
import com.qq.client.net.ImageLoader;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.QzoneParser;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 自己的 QQ 空间:资料、说说列表、发说说、删除/改权限。 */
public class QzoneOwnScreen extends Screen {

    private static final int PAGE = 5;
    private static final int THUMB = 56;

    private final Vector posts = new Vector();
    private final Hashtable images = new Hashtable();
    private final Hashtable imagePending = new Hashtable();
    private final Vector thumbOrder = new Vector();
    private static final int MAX_THUMBS = 40;
    private String profileName = "";
    private String profileDesc = "";
    private String profileError = "";
    private String error = "";
    private boolean loading;
    private boolean hasMore;
    private boolean active;
    private int seenEpoch;
    private int listSeq;
    private int scrollPx;
    private int pressY = -1;
    private int pressScroll;
    private int pressIndex = -1;
    private boolean pressCompose;
    private boolean pressMore;
    private boolean dragged;
    private QzonePost menuPost;

    public QzoneOwnScreen() {
        title = "我的空间";
    }

    public void init(UIManager u) {
        super.init(u);
    }

    public void onShow() {
        active = true;
        int now = session.connectionEpoch();
        if (now != seenEpoch) {
            seenEpoch = now;
            loading = false;
        }
        if (posts.size() == 0 && !loading) {
            loadProfile();
            loadPosts(true);
        } else {
            repaint();
        }
    }

    public void onHide() {
        active = false;
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_BYE) {
            loading = false;
            repaint();
        }
    }

    public boolean onBack() {
        return false;
    }

    private void loadProfile() {
        final int epoch = session.connectionEpoch();
        session.requestQzone("get_qzone_profile", Api.params(), new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch()) {
                            return;
                        }
                        if (ok) {
                            QzoneProfile p = QzoneParser.parseProfile(data);
                            profileName = p.name;
                            profileDesc = p.description;
                            profileError = "";
                            repaint();
                        } else {
                            profileError = message == null ? "空间资料加载失败" : message;
                            repaint();
                        }
                    }
                });
            }
        });
    }

    private void loadPosts(final boolean reset) {
        if (loading && !reset) {
            return;
        }
        if (reset) {
            listSeq++;
        }
        final int mine = listSeq;
        loading = true;
        error = "";
        repaint();
        final int epoch = session.connectionEpoch();
        final int pos = reset ? 0 : posts.size();
        Hashtable p = Api.params();
        p.put("pos", new Integer(pos));
        p.put("num", new Integer(PAGE));
        session.requestQzone("get_qzone_msg_list", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch() || mine != listSeq) {
                            return;
                        }
                        loading = false;
                        if (!ok) {
                            error = message == null ? "加载失败" : message;
                            repaint();
                            return;
                        }
                        if (!reset && pos != posts.size()) {
                            return;
                        }
                        QzonePostPage page = QzoneParser.parsePosts(data);
                        if (reset) {
                            posts.removeAllElements();
                        }
                        for (int i = 0; i < page.posts.size(); i++) {
                            posts.addElement(page.posts.elementAt(i));
                        }
                        hasMore = page.posts.size() > 0 && posts.size() < page.total;
                        error = posts.size() == 0 ? "还没有说说" : "";
                        repaint();
                    }
                });
            }
        });
    }

    public void paint(Graphics g) {
        paintTitle(g);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("刷新", w - 12, (UI.TITLE_H - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.RIGHT);
        int top = UI.TITLE_H + 4;
        int bottom = h - 4;
        int contentH = 96;
        for (int i = 0; i < posts.size(); i++) {
            contentH += cardHeight((QzonePost) posts.elementAt(i)) + 8;
        }
        contentH += 40;
        int maxScroll = contentH - (bottom - top);
        if (maxScroll < 0) {
            maxScroll = 0;
        }
        if (scrollPx > maxScroll) {
            scrollPx = maxScroll;
        }
        int y = top - scrollPx;
        g.clipRect(2, top, w - 4, bottom - top);
        g.setColor(UI.C_TEXT);
        g.setFont(UI.F_MED);
        g.drawString(UI.cut(profileName.length() == 0 ? "我的空间" : profileName, 18),
                16, y + 8, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String desc = profileDesc;
        if (desc.length() == 0 && profileError.length() > 0) {
            desc = profileError;
            g.setColor(UI.C_RED);
        }
        g.drawString(UI.cut(desc, 30), 16, y + 28, Graphics.TOP | Graphics.LEFT);
        drawButton(g, 16, y + 52, 90, "发说说", true);
        y += 96;
        for (int i = 0; i < posts.size(); i++) {
            QzonePost p = (QzonePost) posts.elementAt(i);
            int ch = cardHeight(p);
            if (y + ch >= top && y <= bottom) {
                paintPost(g, p, y, ch);
            }
            y += ch + 8;
        }
        if (loading) {
            g.setColor(UI.C_DIM);
            g.setFont(UI.F_SMALL);
            g.drawString("加载中…", w / 2, bottom - 22, Graphics.TOP | Graphics.HCENTER);
        } else if (error.length() > 0) {
            g.setColor(UI.C_RED);
            g.setFont(UI.F_SMALL);
            g.drawString(UI.cut(error, 28), w / 2, bottom - 24, Graphics.TOP | Graphics.HCENTER);
        } else if (hasMore) {
            g.setColor(UI.C_ACCENT);
            g.setFont(UI.F_SMALL);
            g.drawString("加载更多", w / 2, y + 14, Graphics.TOP | Graphics.HCENTER);
        }
        g.setClip(0, 0, w, h);
        drawPopup(g);
    }

    private void drawButton(Graphics g, int x, int y, int bw, String label, boolean primary) {
        g.setColor(primary ? UI.C_ACCENT : 0xE8EDF3);
        g.fillRoundRect(x, y, bw, 32, 8, 8);
        g.setFont(UI.F_SMALL);
        g.setColor(primary ? 0xFFFFFF : UI.C_TEXT);
        g.drawString(label, x + bw / 2, y + (32 - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    private void paintPost(Graphics g, QzonePost p, int top, int ch) {
        UI.card(g, 8, top, w - 16, ch);
        Vector lines = wrap(p.content == null ? "" : p.content, UI.F_MED, w - 32, 8);
        int lineH = UI.F_MED.getHeight() + 2;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString((String) lines.elementAt(i), 16, top + 10 + i * lineH,
                    Graphics.TOP | Graphics.LEFT);
        }
        int y = top + 12 + lines.size() * lineH;
        if (p.images != null && p.images.size() > 0) {
            int n = p.images.size();
            if (n > 3) {
                n = 3;
            }
            for (int i = 0; i < n; i++) {
                drawThumb(g, (String) p.images.elementAt(i), 16 + i * (THUMB + 6), y, THUMB, THUMB);
            }
            int more = p.images.size() - n;
            if (more > 0) {
                drawMoreBadge(g, 16 + (n - 1) * (THUMB + 6), y, more);
            }
            y += THUMB + 8;
        }
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String meta = timeText(p.time) + "  ·  评论 " + p.commentNum
                + (p.isPrivate ? "  ·  仅自己可见" : "");
        g.drawString(meta, 16, top + ch - 20, Graphics.TOP | Graphics.LEFT);
    }

    private int cardHeight(QzonePost p) {
        Vector lines = wrap(p.content == null ? "" : p.content, UI.F_MED, w - 32, 8);
        int h0 = 26 + lines.size() * (UI.F_MED.getHeight() + 2) + 22;
        if (p.images != null && p.images.size() > 0) {
            h0 += THUMB + 8;
        }
        return h0;
    }

    /** 多于 3 张时标出剩余数量。 */
    private void drawMoreBadge(Graphics g, int x, int y, int more) {
        int bh = 14;
        g.setColor(0x99000000);
        g.fillRect(x, y + THUMB - bh, THUMB, bh);
        g.setColor(0xFFFFFF);
        g.setFont(UI.F_SMALL);
        g.drawString("+" + more, x + THUMB / 2, y + THUMB - bh
                - (bh - UI.F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
    }

    private void drawThumb(Graphics g, String url, int x, int y, int tw, int th) {
        Image img = (Image) images.get(url);
        if (img == null) {
            ensureImage(url);
            g.setColor(0xEEF2F6);
            g.fillRoundRect(x, y, tw, th, 4, 4);
            return;
        }
        g.drawImage(img, x, y, Graphics.TOP | Graphics.LEFT);
    }

    private void ensureImage(final String url) {
        if (url == null || url.length() == 0 || images.containsKey(url) || imagePending.containsKey(url)) {
            return;
        }
        if (ImageLoader.isFailed(url)) {
            return;
        }
        imagePending.put(url, Boolean.TRUE);
        ImageLoader.load(url, new ImageLoader.Listener() {
            public void imageLoaded(String u, final Image img) {
                postUi(new Runnable() {
                    public void run() {
                        imagePending.remove(url);
                        if (img == null) {
                            return;
                        }
                        if (img != null) {
                            Image scaled = null;
                            try {
                                scaled = scaleNearest(img, THUMB, THUMB);
                            } catch (Throwable t) {
                                ImageLoader.markFailed(url);
                            }
                            if (scaled != null) {
                                if (!images.containsKey(url)) {
                                    thumbOrder.addElement(url);
                                }
                                images.put(url, scaled);
                                while (thumbOrder.size() > MAX_THUMBS) {
                                    String old = (String) thumbOrder.elementAt(0);
                                    thumbOrder.removeElementAt(0);
                                    images.remove(old);
                                }
                            }
                        }
                        repaint();
                    }
                });
            }
        });
    }

    private static Image scaleNearest(Image src, int tw, int th) {
        int w0 = src.getWidth();
        int h0 = src.getHeight();
        if (w0 <= 0 || h0 <= 0) {
            return src;
        }
        int[] srcPix = new int[w0 * h0];
        src.getRGB(srcPix, 0, w0, 0, 0, w0, h0);
        int[] dst = new int[tw * th];
        for (int y = 0; y < th; y++) {
            int sy = y * h0 / th;
            for (int x = 0; x < tw; x++) {
                dst[y * tw + x] = srcPix[sy * w0 + x * w0 / tw];
            }
        }
        return Image.createRGBImage(dst, tw, th, true);
    }

    private static Vector wrap(String s, Font f, int maxW, int maxLines) {
        Vector out = new Vector();
        if (s == null) {
            return out;
        }
        String[] parts = splitLines(s);
        for (int p = 0; p < parts.length; p++) {
            String line = parts[p];
            StringBuffer cur = new StringBuffer();
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                String test = cur.toString() + c;
                if (cur.length() > 0 && f.stringWidth(test) > maxW) {
                    out.addElement(cur.toString());
                    if (out.size() >= maxLines) {
                        out.setElementAt(((String) out.elementAt(out.size() - 1)) + "…",
                                out.size() - 1);
                        return out;
                    }
                    cur.setLength(0);
                }
                cur.append(c);
            }
            if (cur.length() > 0) {
                out.addElement(cur.toString());
            } else if (line.length() == 0) {
                out.addElement("");
            }
            if (out.size() >= maxLines) {
                return out;
            }
        }
        return out;
    }

    private static String[] splitLines(String s) {
        Vector v = new Vector();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') {
                v.addElement(s.substring(start, i));
                start = i + 1;
            }
        }
        v.addElement(s.substring(start));
        String[] out = new String[v.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = (String) v.elementAt(i);
        }
        return out;
    }

    private static String timeText(long sec) {
        if (sec <= 0) {
            return "";
        }
        Calendar c = Calendar.getInstance();
        c.setTime(new Date(sec * 1000L));
        int mo = c.get(Calendar.MONTH) + 1;
        int d = c.get(Calendar.DAY_OF_MONTH);
        int hh = c.get(Calendar.HOUR_OF_DAY);
        int mm = c.get(Calendar.MINUTE);
        StringBuffer sb = new StringBuffer();
        if (mo < 10) {
            sb.append('0');
        }
        sb.append(mo).append('-');
        if (d < 10) {
            sb.append('0');
        }
        sb.append(d).append(' ');
        if (hh < 10) {
            sb.append('0');
        }
        sb.append(hh).append(':');
        if (mm < 10) {
            sb.append('0');
        }
        sb.append(mm);
        return sb.toString();
    }

    public void pointerPressed(int px, int py) {
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        pressY = py;
        pressScroll = scrollPx;
        pressIndex = -1;
        pressCompose = false;
        pressMore = false;
        dragged = false;
        if (py < UI.TITLE_H) {
            if (px < 30) {
                if (!onBack()) {
                    ui.back();
                }
                return;
            }
            if (px > w - 64) {
                loadProfile();
                loadPosts(true);
            }
            return;
        }
        int top = UI.TITLE_H + 4;
        int y = top - scrollPx;
        if (py >= y + 52 && py <= y + 84) {
            pressCompose = true;
            return;
        }
        y += 96;
        for (int i = 0; i < posts.size(); i++) {
            int ch = cardHeight((QzonePost) posts.elementAt(i));
            if (py >= y && py < y + ch) {
                pressIndex = i;
                return;
            }
            y += ch + 8;
        }
        if (py >= y && py < y + 40) {
            pressMore = true;
        }
    }

    public void pointerDragged(int px, int py) {
        if (hasPopup()) {
            super.pointerDragged(px, py);
            return;
        }
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -5 || d > 5) {
            dragged = true;
        }
        scrollPx = pressScroll + d;
        if (scrollPx < 0) {
            scrollPx = 0;
        }
        int contentH = 96;
        for (int i = 0; i < posts.size(); i++) {
            contentH += cardHeight((QzonePost) posts.elementAt(i)) + 8;
        }
        contentH += 40;
        int max = contentH - (h - 4 - (UI.TITLE_H + 4));
        if (max < 0) {
            max = 0;
        }
        if (scrollPx > max) {
            scrollPx = max;
        }
        repaint();
    }

    public void pointerReleased(int px, int py) {
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        if (!dragged) {
            if (pressCompose) {
                ui.push(new QzoneComposeScreen(new QzoneComposeScreen.Listener() {
                    public void onPosted() {
                        repliesRefresh();
                    }
                }));
            } else if (pressIndex >= 0 && pressIndex < posts.size()) {
                menuPost = (QzonePost) posts.elementAt(pressIndex);
                if (!menuPost.tid.equals("")) {
                    openMenu(new String[] { "删除这条说说",
                            menuPost.isPrivate ? "改为所有人可见" : "改为仅自己可见", "取消" });
                }
            } else if (pressMore) {
                loadPosts(false);
            }
        }
        pressY = -1;
        pressIndex = -1;
        pressCompose = false;
        pressMore = false;
    }

    private void repliesRefresh() {
        posts.removeAllElements();
        hasMore = false;
        loadProfile();
        loadPosts(true);
    }

    protected void menuSelected(int index, String label) {
        if (menuPost == null) {
            return;
        }
        if (index == 2) {
            return;
        }
        Hashtable p = Api.params();
        p.put("tid", menuPost.tid);
        final boolean deleting = index == 0;
        if (!deleting) {
            p.put("ugc_right", new Integer(menuPost.isPrivate ? 1 : 64));
        }
        final int epoch = session.connectionEpoch();
        session.requestQzone(deleting ? "delete_qzone_msg" : "set_qzone_msg_right", p,
                new Api.Result() {
                    public void onResult(final Object data, final boolean ok, final String message) {
                        postUi(new Runnable() {
                            public void run() {
                                if (epoch != session.connectionEpoch()) {
                                    return;
                                }
                                if (!ok) {
                                    if (ui.isCurrent(QzoneOwnScreen.this)) {
                                        ui.alert(message == null ? "操作失败" : message);
                                    }
                                    return;
                                }
                                repliesRefresh();
                            }
                        });
                    }
                });
    }

    private void postUi(final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    if (ui.containsScreen(QzoneOwnScreen.this)) {
                        r.run();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
