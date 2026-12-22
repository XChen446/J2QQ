package com.qq.client.ui.screens;

import java.util.Calendar;
import java.util.Date;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Font;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.Session;
import com.qq.client.model.QzoneComment;
import com.qq.client.model.QzoneDetail;
import com.qq.client.model.QzoneFeed;
import com.qq.client.model.QzoneFeedPage;
import com.qq.client.net.ImageLoader;
import com.qq.client.net.Json;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.QzoneParser;
import com.qq.client.onebot.Segment;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 空间好友动态:只读列表 + 说说详情/评论(后续阶段再加互动)。 */
public class QzoneScreen extends Screen {

    private static final int PAGE = 5;
    private static final int THUMB = 64;
    private static final int GAP = 8;

    private final Vector feeds = new Vector();
    private final Hashtable images = new Hashtable();
    private final Hashtable imagePending = new Hashtable();
    private final Vector comments = new Vector();
    private final Vector commentTops = new Vector();
    private final Vector commentHeights = new Vector();
    private QzoneComment menuComment;

    private boolean active;
    private boolean loading;
    private boolean hasMore;
    private boolean detailMode;
    private boolean detailLoading;
    private String nextCursor;
    private String error = "";
    private String detailError = "";
    private QzoneFeed selected;

    private int scrollPx;
    private int detailScroll;
    private int pressY = -1;
    private int pressScroll;
    private int pressIndex = -1;
    private boolean pressRefresh;
    private boolean pressMore;
    private boolean dragged;

    public QzoneScreen() {
        title = "空间动态";
    }

    public void init(UIManager u) {
        super.init(u);
    }

    public void onShow() {
        active = true;
        if (feeds.size() == 0 && !loading) {
            loadPage(true);
        }
    }

    public void onHide() {
        active = false;
    }

    public boolean onBack() {
        if (detailMode) {
            detailMode = false;
            selected = null;
            comments.removeAllElements();
            detailScroll = 0;
            title = "空间动态";
            repaint();
            return true;
        }
        return false;
    }

    private void loadPage(final boolean reset) {
        if (loading) {
            return;
        }
        if (!reset && (!hasMore || nextCursor == null || nextCursor.length() == 0)) {
            return;
        }
        loading = true;
        error = "";
        repaint();
        Hashtable p = Api.params();
        if (!reset && nextCursor != null && nextCursor.length() > 0) {
            p.put("cursor", nextCursor);
        } else {
            p.put("page_num", new Integer(1));
        }
        p.put("count", new Integer(PAGE));
        session.requestQzone("get_qzone_feeds", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        loading = false;
                        if (!ok) {
                            error = message == null ? "加载失败" : message;
                            repaint();
                            return;
                        }
                        QzoneFeedPage page = QzoneParser.parseFeeds(data);
                        if (reset) {
                            feeds.removeAllElements();
                        }
                        for (int i = 0; i < page.feeds.size(); i++) {
                            feeds.addElement(page.feeds.elementAt(i));
                        }
                        nextCursor = page.nextCursor;
                        hasMore = page.hasMore && nextCursor != null && nextCursor.length() > 0;
                        error = feeds.size() == 0 ? "暂无动态" : "";
                        repaint();
                    }
                });
            }
        });
    }

    private void openDetail(QzoneFeed feed) {
        selected = feed;
        detailMode = true;
        detailScroll = 0;
        comments.removeAllElements();
        detailError = "";
        title = "空间详情";
        repaint();
        if (!feed.hasTid()) {
            detailError = "这条动态没有可用的说说编号";
            repaint();
            return;
        }
        detailLoading = true;
        Hashtable p = Api.params();
        p.put("tid", feed.tid);
        p.put("target_uin", new Long(feed.uin));
        p.put("pos", new Integer(0));
        p.put("num", new Integer(20));
        session.requestQzone("get_qzone_msg_detail", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        detailLoading = false;
                        if (!ok) {
                            detailError = message == null ? "评论加载失败" : message;
                            repaint();
                            return;
                        }
                        QzoneDetail d = QzoneParser.parseDetail(data);
                        comments.removeAllElements();
                        for (int i = 0; i < d.comments.size(); i++) {
                            comments.addElement(d.comments.elementAt(i));
                        }
                        if (d.content != null && d.content.length() > 0
                                && (selected.content == null || selected.content.length() == 0)) {
                            selected.content = d.content;
                        }
                        detailError = "";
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
        if (detailMode) {
            paintDetail(g);
        } else {
            paintFeed(g);
        }
    }

    private void paintFeed(Graphics g) {
        int top = UI.TITLE_H + 4;
        int bottom = h - 4;
        int contentH = 0;
        for (int i = 0; i < feeds.size(); i++) {
            contentH += cardHeight((QzoneFeed) feeds.elementAt(i)) + 8;
        }
        contentH += 48;
        int maxScroll = contentH - (bottom - top);
        if (maxScroll < 0) {
            maxScroll = 0;
        }
        if (scrollPx > maxScroll) {
            scrollPx = maxScroll;
        }
        g.clipRect(4, top, w - 8, bottom - top);
        int y = top - scrollPx;
        for (int i = 0; i < feeds.size(); i++) {
            QzoneFeed f = (QzoneFeed) feeds.elementAt(i);
            int ch = cardHeight(f);
            if (y + ch >= top && y <= bottom) {
                paintFeedCard(g, f, y, ch);
            }
            y += ch + 8;
        }
        if (loading) {
            g.setColor(UI.C_DIM);
            g.setFont(UI.F_SMALL);
            g.drawString("加载中…", w / 2, bottom - 22, Graphics.TOP | Graphics.HCENTER);
        } else if (error != null && error.length() > 0) {
            g.setColor(UI.C_RED);
            g.setFont(UI.F_SMALL);
            g.drawString(UI.cut(error, 28), w / 2, bottom - 24, Graphics.TOP | Graphics.HCENTER);
        } else if (hasMore) {
            g.setColor(UI.C_ACCENT);
            g.setFont(UI.F_SMALL);
            g.drawString("加载更多", w / 2, y + 14, Graphics.TOP | Graphics.HCENTER);
        } else {
            g.setColor(UI.C_DIM);
            g.setFont(UI.F_SMALL);
            g.drawString("没有更多动态了", w / 2, y + 14, Graphics.TOP | Graphics.HCENTER);
        }
        g.setClip(0, 0, w, h);
    }

    private void paintFeedCard(Graphics g, QzoneFeed f, int top, int ch) {
        int left = 8;
        int width = w - 16;
        UI.card(g, left, top, width, ch);
        AvatarView.draw(g, left + 10, top + 8, 28, UI.nameColor(f.nickname), f.nickname, f.uin);
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString(UI.cut(f.nickname.length() == 0 ? Long.toString(f.uin) : f.nickname, 12),
                left + 46, top + 9, Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString(timeText(f.time), left + 46, top + 28, Graphics.TOP | Graphics.LEFT);

        Vector lines = wrap(f.content == null ? "" : f.content, UI.F_MED, width - 20, 6);
        int lineH = UI.F_MED.getHeight() + 2;
        int y = top + 44;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString((String) lines.elementAt(i), left + 10, y + i * lineH,
                    Graphics.TOP | Graphics.LEFT);
        }
        y += lines.size() * lineH;
        if (f.images != null && f.images.size() > 0) {
            y += 6;
            int n = f.images.size();
            if (n > 3) {
                n = 3;
            }
            for (int i = 0; i < n; i++) {
                String url = (String) f.images.elementAt(i);
                int x = left + 10 + i * (THUMB + 6);
                drawThumb(g, url, x, y, THUMB, THUMB);
            }
            y += THUMB + 6;
        }
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String stat = "赞 " + (f.likeCount < 0 ? "—" : Integer.toString(f.likeCount))
                + "  ·  评论 " + (f.commentCount < 0 ? "—" : Integer.toString(f.commentCount));
        g.drawString(stat, left + 10, top + ch - 20, Graphics.TOP | Graphics.LEFT);
    }

    private void paintDetail(Graphics g) {
        int top = UI.TITLE_H + 4;
        int bottom = h - 4;
        int y = top - detailScroll;
        commentTops.removeAllElements();
        commentHeights.removeAllElements();
        if (selected == null) {
            return;
        }
        Vector lines = wrap(selected.content == null ? "" : selected.content,
                UI.F_MED, w - 28, 1000);
        int lineH = UI.F_MED.getHeight() + 2;
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        int contentH = 12 + lines.size() * lineH;
        for (int i = 0; i < lines.size(); i++) {
            g.drawString((String) lines.elementAt(i), 14, y + 10 + i * lineH,
                    Graphics.TOP | Graphics.LEFT);
        }
        y += contentH;
        if (selected.images != null && selected.images.size() > 0) {
            int n = selected.images.size();
            if (n > 3) {
                n = 3;
            }
            for (int i = 0; i < n; i++) {
                drawThumb(g, (String) selected.images.elementAt(i),
                        14 + i * (THUMB + 6), y + 4, THUMB, THUMB);
            }
            y += THUMB + 12;
        }
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString(timeText(selected.time) + "  ·  评论 "
                + (selected.commentCount < 0 ? "—" : Integer.toString(selected.commentCount)),
                14, y + 4, Graphics.TOP | Graphics.LEFT);
        y += 26;
        if (detailLoading) {
            g.setColor(UI.C_DIM);
            g.drawString("评论加载中…", 14, y, Graphics.TOP | Graphics.LEFT);
        } else if (detailError != null && detailError.length() > 0) {
            g.setColor(UI.C_RED);
            g.drawString(UI.cut(detailError, 30), 14, y, Graphics.TOP | Graphics.LEFT);
        } else if (comments.size() == 0) {
            g.setColor(UI.C_DIM);
            g.drawString("还没有评论", 14, y, Graphics.TOP | Graphics.LEFT);
        } else {
            for (int i = 0; i < comments.size(); i++) {
                QzoneComment c = (QzoneComment) comments.elementAt(i);
                Vector cl = wrap(c.content, UI.F_SMALL, w - 28, 8);
                int ch = 18 + cl.size() * (UI.F_SMALL.getHeight() + 1) + 8;
                int ctop = y;
                g.setColor(UI.C_LINE);
                g.drawLine(14, y, w - 14, y);
                y += 4;
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_TEXT);
                g.drawString(UI.cut(c.name, 14), 14, y, Graphics.TOP | Graphics.LEFT);
                g.setColor(UI.C_DIM);
                g.drawString(timeText(c.time), w - 14, y, Graphics.TOP | Graphics.RIGHT);
                y += 16;
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_TEXT);
                for (int j = 0; j < cl.size(); j++) {
                    g.drawString((String) cl.elementAt(j), 14, y + j * (UI.F_SMALL.getHeight() + 1),
                            Graphics.TOP | Graphics.LEFT);
                }
                y += ch;
                commentTops.addElement(new Integer(ctop));
                commentHeights.addElement(new Integer(y - ctop));
            }
        }
        drawDetailActions(g);
    }

    private void drawDetailActions(Graphics g) {
        int top = h - 44;
        int bw = (w - 36) / 3;
        g.setColor(0xF5F7FA);
        g.fillRect(0, top, w, 44);
        g.setColor(UI.C_LINE);
        g.drawLine(0, top, w, top);
        for (int i = 0; i < 3; i++) {
            int x = 9 + i * (bw + 9);
            g.setColor(i == 0 ? UI.C_ACCENT : 0xE8EDF3);
            g.fillRoundRect(x, top + 7, bw, 30, 7, 7);
            g.setFont(UI.F_SMALL);
            g.setColor(i == 0 ? 0xFFFFFF : UI.C_TEXT);
            g.drawString(i == 0 ? "赞" : (i == 1 ? "评论" : "分享"),
                    x + bw / 2, top + 7 + (30 - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
        }
    }

    private void shareSelected() {
        if (selected == null || !selected.hasTid()) {
            ui.alert("这条动态没有可分享的编号");
            return;
        }
        Hashtable p = Api.params();
        p.put("tid", selected.tid);
        session.requestQzone("get_qzone_feed_detail", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (!ok) {
                            ui.alert(message == null ? "读取动态失败" : message);
                            return;
                        }
                        Hashtable h = Json.map(data);
                        final Object feed = h == null ? null : h.get("feed");
                        if (feed == null) {
                            ui.alert("动态详情为空");
                            return;
                        }
                        Hashtable p2 = Api.params();
                        p2.put("feed", feed);
                        session.requestQzone("get_qzone_share_ark", p2, new Api.Result() {
                            public void onResult(final Object arkData, final boolean ok2,
                                    final String message2) {
                                postUi(new Runnable() {
                                    public void run() {
                                        if (!ok2) {
                                            ui.alert(message2 == null ? "生成分享卡片失败" : message2);
                                            return;
                                        }
                                        Hashtable a = Json.map(arkData);
                                        final String ark = Json.str(a, "ark");
                                        if (ark.length() == 0) {
                                            ui.alert("分享卡片为空");
                                            return;
                                        }
                                        if (Boolean.TRUE.equals(a.get("requires_confirmation"))) {
                                            String notice = Json.str(a, "notice");
                                            ui.alert(notice.length() == 0
                                                    ? "协议端要求确认后才能分享" : notice);
                                            return;
                                        }
                                        ui.push(new ForwardPickerScreen(
                                                new ForwardPickerScreen.Listener() {
                                                    public void onPick(String key) {
                                                        session.sendRawSegments(key,
                                                                Segment.jsonSegment(ark),
                                                                new Api.Result() {
                                                                    public void onResult(
                                                                            Object sent,
                                                                            final boolean ok3,
                                                                            final String message3) {
                                                                        postUi(new Runnable() {
                                                                            public void run() {
                                                                                ui.alert(ok3
                                                                                        ? "分享卡片已发送"
                                                                                        : (message3 == null
                                                                                                ? "发送失败"
                                                                                                : message3));
                                                                            }
                                                                        });
                                                                    }
                                                                });
                                                    }
                                                }));
                                    }
                                });
                            }
                        });
                    }
                });
            }
        });
    }

    private void likeSelected() {
        if (selected == null || !selected.hasTid()) {
            ui.alert("这条动态没有可用编号");
            return;
        }
        Hashtable p = Api.params();
        p.put("tid", selected.tid);
        p.put("target_uin", new Long(selected.uin));
        p.put("abstime", new Long(selected.time));
        session.requestQzone("like_qzone", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (ok) {
                            if (selected.likeCount >= 0) {
                                selected.likeCount++;
                            }
                            ui.alert("已点赞");
                            repaint();
                        } else {
                            ui.alert(message == null ? "点赞失败" : message);
                        }
                    }
                });
            }
        });
    }

    private void openComment(QzoneComment parent) {
        ui.push(new QzoneCommentScreen(selected, parent, new QzoneCommentScreen.Listener() {
            public void onCommented() {
                openDetail(selected);
            }
        }));
    }

    private int hitComment(int py) {
        for (int i = 0; i < commentTops.size(); i++) {
            int top = ((Integer) commentTops.elementAt(i)).intValue();
            int h0 = ((Integer) commentHeights.elementAt(i)).intValue();
            if (py >= top && py < top + h0) {
                return i;
            }
        }
        return -1;
    }

    protected void menuSelected(int index, String label) {
        if (menuComment == null) {
            return;
        }
        if ("回复".equals(label)) {
            openComment(menuComment);
        } else if ("拉黑此人".equals(label)) {
            ban(menuComment);
        }
        menuComment = null;
    }

    private void ban(QzoneComment c) {
        if (c == null || c.uin <= 0) {
            return;
        }
        Hashtable p = Api.params();
        p.put("target_uin", new Long(c.uin));
        p.put("enable", Boolean.TRUE);
        session.requestQzone("set_qzone_ban", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        ui.alert(ok ? "已拉黑该用户" : (message == null ? "操作失败" : message));
                    }
                });
            }
        });
    }

    private int cardHeight(QzoneFeed f) {
        Vector lines = wrap(f.content == null ? "" : f.content, UI.F_MED, w - 16 - 20, 6);
        int h0 = 44 + lines.size() * (UI.F_MED.getHeight() + 2) + 22;
        if (f.images != null && f.images.size() > 0) {
            h0 += THUMB + 6;
        }
        return h0;
    }

    private void drawThumb(Graphics g, String url, int x, int y, int tw, int th) {
        Image img = (Image) images.get(url);
        if (img == null) {
            ensureImage(url);
            g.setColor(0xEEF2F6);
            g.fillRoundRect(x, y, tw, th, 4, 4);
            g.setColor(UI.C_DIM);
            g.setFont(UI.F_SMALL);
            g.drawString("图", x + tw / 2, y + th / 2 - UI.F_SMALL.getHeight() / 2,
                    Graphics.TOP | Graphics.HCENTER);
            return;
        }
        g.drawImage(img, x, y, Graphics.TOP | Graphics.LEFT);
    }

    private void ensureImage(final String url) {
        if (url == null || url.length() == 0 || images.containsKey(url) || imagePending.containsKey(url)) {
            return;
        }
        imagePending.put(url, Boolean.TRUE);
        ImageLoader.load(url, new ImageLoader.Listener() {
            public void imageLoaded(String u, final Image img) {
                postUi(new Runnable() {
                    public void run() {
                        imagePending.remove(url);
                        if (img != null) {
                            try {
                                Image scaled = scaleNearest(img, THUMB, THUMB);
                                images.put(url, scaled);
                            } catch (Throwable ignored) {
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
                        String last = (String) out.elementAt(out.size() - 1);
                        out.setElementAt(last + "…", out.size() - 1);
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
        pressY = py;
        pressScroll = detailMode ? detailScroll : scrollPx;
        pressIndex = -1;
        pressRefresh = false;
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
                pressRefresh = true;
            }
            return;
        }
        if (detailMode) {
            if (py >= h - 44) {
                int bw = (w - 36) / 3;
                int zone = (px - 9) / (bw + 9);
                if (zone <= 0) {
                    likeSelected();
                } else if (zone == 1) {
                    openComment(null);
                } else {
                    shareSelected();
                }
                return;
            }
            int ci = hitComment(py);
            if (ci >= 0 && ci < comments.size()) {
                menuComment = (QzoneComment) comments.elementAt(ci);
                if (menuComment.uin > 0 && menuComment.uin == session.qq) {
                    openMenu(new String[] { "回复", "取消" });
                } else {
                    openMenu(new String[] { "回复", "拉黑此人", "取消" });
                }
            }
            return;
        }
        int top = UI.TITLE_H + 4;
        int y = top - scrollPx;
        for (int i = 0; i < feeds.size(); i++) {
            QzoneFeed f = (QzoneFeed) feeds.elementAt(i);
            int ch = cardHeight(f);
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
        if (pressY < 0) {
            return;
        }
        int d = pressY - py;
        if (d < -5 || d > 5) {
            dragged = true;
        }
        if (detailMode) {
            detailScroll = pressScroll + d;
            if (detailScroll < 0) {
                detailScroll = 0;
            }
        } else {
            scrollPx = pressScroll + d;
            if (scrollPx < 0) {
                scrollPx = 0;
            }
        }
        repaint();
    }

    public void pointerReleased(int px, int py) {
        if (!dragged) {
            if (pressRefresh) {
                if (detailMode) {
                    openDetail(selected);
                } else {
                    loadPage(true);
                }
            } else if (detailMode) {
                // 详情页暂时只读
            } else if (pressIndex >= 0 && pressIndex < feeds.size()) {
                openDetail((QzoneFeed) feeds.elementAt(pressIndex));
            } else if (pressMore) {
                loadPage(false);
            }
        }
        pressY = -1;
        pressIndex = -1;
        pressRefresh = false;
        pressMore = false;
    }

    private void postUi(final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    if (active) {
                        r.run();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
