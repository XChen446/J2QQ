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
    private final Vector thumbOrder = new Vector();
    private static final int MAX_THUMBS = 40;
    private final Vector comments = new Vector();
    private final Vector commentTops = new Vector();
    private final Vector commentHeights = new Vector();
    private final Vector commentOwners = new Vector();
    private QzoneComment menuComment;

    private boolean active;
    private int seenEpoch;
    private boolean loading;
    private boolean hasMore;
    private boolean detailMode;
    private boolean detailLoading;
    private boolean commentsMore;
    private boolean commentPaging;
    private int commentTotal = -1;
    private boolean commentNoProgress;
    private String commentError = "";
    private boolean pressDetailMore;
    private int detailMoreTop = -1;
    private int detailSeq;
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
    private int pressAction = -1;
    private QzoneComment pressComment;
    private boolean dragged;

    public QzoneScreen() {
        title = "空间动态";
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
            detailLoading = false;
            commentPaging = false;
        }
        if (feeds.size() == 0 && !loading) {
            loadPage(true);
        }
    }

    public void onHide() {
        active = false;
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_BYE) {
            loading = false;
            detailLoading = false;
            commentPaging = false;
            repaint();
        }
    }

    public boolean onBack() {
        if (detailMode) {
            detailSeq++;
            detailMode = false;
            detailLoading = false;
            commentPaging = false;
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
        final int epoch = session.connectionEpoch();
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
                        if (epoch != session.connectionEpoch()) {
                            return;
                        }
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
        detailLoading = false;
        detailScroll = 0;
        comments.removeAllElements();
        commentsMore = false;
        commentPaging = false;
        commentTotal = -1;
        commentNoProgress = false;
        commentError = "";
        detailError = "";
        title = "空间详情";
        detailSeq++;
        requestDetail(feed, 0, true);
    }

    private void requestDetail(final QzoneFeed feed, final int pos, final boolean reset) {
        // 首次打开、刷新和翻页共用校验，不能沿用上一条动态的加载状态。
        if (feed == null || !feed.hasTid() || feed.uin <= 0) {
            detailLoading = false;
            commentPaging = false;
            commentsMore = false;
            detailError = feed == null || !feed.hasTid()
                    ? "这条动态没有可用的说说编号" : "这条动态缺少作者编号";
            repaint();
            return;
        }
        if (!reset && (commentPaging || !commentsMore || detailLoading)) {
            return;
        }
        if (reset) {
            commentPaging = false;
            detailError = "";
            commentError = "";
        }
        detailLoading = reset;
        if (!reset) {
            commentPaging = true;
        }
        repaint();
        final int mine = detailSeq;
        final int epoch = session.connectionEpoch();
        Hashtable p = Api.params();
        p.put("tid", feed.tid);
        p.put("target_uin", new Long(feed.uin));
        p.put("pos", new Integer(pos));
        p.put("num", new Integer(20));
        session.requestQzone("get_qzone_msg_detail", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch() || mine != detailSeq
                                || !detailMode || selected != feed) {
                            return;
                        }
                        detailLoading = false;
                        commentPaging = false;
                        if (!ok) {
                            if (reset) {
                                detailError = message == null ? "评论加载失败" : message;
                            } else {
                                commentError = message == null ? "评论加载失败" : message;
                            }
                            repaint();
                            return;
                        }
                        QzoneDetail d = QzoneParser.parseDetail(data);
                        commentError = "";
                        commentTotal = d.commentNum;
                        // 列表接口的 comment_count 实测恒为 null,卡片计数只能用
                        // 详情返回的真实评论数,不猜。
                        feed.commentCount = d.commentNum;
                        commentNoProgress = !reset && d.comments.size() == 0;
                        if (reset) {
                            comments.removeAllElements();
                        }
                        for (int i = 0; i < d.comments.size(); i++) {
                            comments.addElement(d.comments.elementAt(i));
                        }
                        commentsMore = commentTotal >= 0 && comments.size() < commentTotal;
                        if (reset && d.content != null && d.content.length() > 0
                                && (feed.content == null || feed.content.length() == 0
                                || !feed.contentComplete)) {
                            feed.content = d.content;
                            feed.contentComplete = true;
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
            int more = f.images.size() - n;
            if (more > 0) {
                drawMoreBadge(g, left + 10 + (n - 1) * (THUMB + 6), y, more);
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
        clampDetailScroll();
        int y = top - detailScroll;
        commentTops.removeAllElements();
        commentHeights.removeAllElements();
        commentOwners.removeAllElements();
        detailMoreTop = -1;
        if (selected == null) {
            return;
        }
        g.clipRect(2, top, w - 4, h - 44 - top);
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
        } else if (comments.size() == 0 && commentTotal > 0) {
            detailMoreTop = y;
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_ACCENT);
            g.drawString(commentNoProgress
                    ? "本页没有新评论，点按重试"
                    : "加载评论（0 / " + commentTotal + "）", 14, y + 8,
                    Graphics.TOP | Graphics.LEFT);
            y += 26;
        } else if (comments.size() == 0) {
            g.setColor(UI.C_DIM);
            g.drawString("还没有评论", 14, y, Graphics.TOP | Graphics.LEFT);
        } else {
            for (int i = 0; i < comments.size(); i++) {
                QzoneComment c = (QzoneComment) comments.elementAt(i);
                y = paintComment(g, c, 14, y, false);
                for (int j = 0; j < c.replies.size(); j++) {
                    QzoneComment r = (QzoneComment) c.replies.elementAt(j);
                    y = paintComment(g, r, 30, y, true);
                }
            }
        }
        if (commentPaging) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString("评论加载中…", 14, y + 8, Graphics.TOP | Graphics.LEFT);
            y += 26;
        } else if (commentError.length() > 0) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_RED);
            g.drawString(UI.cut(commentError, 30), 14, y + 8, Graphics.TOP | Graphics.LEFT);
            y += 26;
            if (commentsMore) {
                detailMoreTop = y;
                g.setColor(UI.C_ACCENT);
                g.drawString("重试加载更多评论", 14, y + 6, Graphics.TOP | Graphics.LEFT);
                y += 26;
            }
        } else if (commentsMore && comments.size() > 0) {
            detailMoreTop = y;
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_ACCENT);
            g.drawString(commentNoProgress
                    ? "本页没有新评论，点按重试"
                    : "加载更多评论（已显示 " + comments.size() + " / "
                    + (commentTotal < 0 ? "?" : Integer.toString(commentTotal)) + "）",
                    14, y + 8, Graphics.TOP | Graphics.LEFT);
            y += 26;
        } else if (comments.size() > 0) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            if (commentTotal >= 0 && comments.size() < commentTotal) {
                g.drawString("评论未完整加载（" + comments.size() + " / " + commentTotal + "）",
                        14, y + 8, Graphics.TOP | Graphics.LEFT);
            } else {
                g.drawString("已显示全部评论（" + comments.size() + "）", 14, y + 8,
                        Graphics.TOP | Graphics.LEFT);
            }
            y += 26;
        }
        g.setClip(0, 0, w, h);
        drawDetailActions(g);
    }

    /** 绘制一条评论或内联回复，同时记录真实命中区。 */
    private int paintComment(Graphics g, QzoneComment c, int left, int y, boolean reply) {
        Vector cl = wrap(c.content, UI.F_SMALL, w - left - 14, 8);
        int ch = 18 + cl.size() * (UI.F_SMALL.getHeight() + 1) + 8;
        int ctop = y;
        g.setColor(UI.C_LINE);
        g.drawLine(left, y, w - 14, y);
        y += 4;
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_TEXT);
        g.drawString((reply ? "↳ " : "") + UI.cut(c.name, 14), left, y,
                Graphics.TOP | Graphics.LEFT);
        g.setColor(UI.C_DIM);
        g.drawString(timeText(c.time), w - 14, y, Graphics.TOP | Graphics.RIGHT);
        y += 16;
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_TEXT);
        for (int j = 0; j < cl.size(); j++) {
            g.drawString((String) cl.elementAt(j), left, y + j * (UI.F_SMALL.getHeight() + 1),
                    Graphics.TOP | Graphics.LEFT);
        }
        y += ch;
        commentTops.addElement(new Integer(ctop));
        commentHeights.addElement(new Integer(y - ctop));
        commentOwners.addElement(c);
        return y;
    }

    private int detailContentHeight() {
        int h0 = 26;
        if (selected == null) {
            return h0;
        }
        Vector lines = wrap(selected.content == null ? "" : selected.content,
                UI.F_MED, w - 28, 1000);
        h0 += 12 + lines.size() * (UI.F_MED.getHeight() + 2);
        if (selected.images != null && selected.images.size() > 0) {
            h0 += THUMB + 12;
        }
        h0 += 26;
        if (comments.size() > 0) {
            for (int i = 0; i < comments.size(); i++) {
                QzoneComment c = (QzoneComment) comments.elementAt(i);
                h0 += commentBlockHeight(c, 14);
                for (int j = 0; j < c.replies.size(); j++) {
                    h0 += commentBlockHeight((QzoneComment) c.replies.elementAt(j), 30);
                }
            }
            if (commentError.length() > 0 && commentsMore) {
                h0 += 52;
            } else {
                h0 += 26;
            }
        } else {
            h0 += commentTotal > 0 ? 26 : 22;
        }
        return h0;
    }

    private int commentBlockHeight(QzoneComment c, int left) {
        Vector cl = wrap(c.content, UI.F_SMALL, w - left - 14, 8);
        return 20 + 18 + cl.size() * (UI.F_SMALL.getHeight() + 1) + 8;
    }

    private void clampDetailScroll() {
        int max = detailContentHeight() - (h - 44 - (UI.TITLE_H + 4));
        if (max < 0) {
            max = 0;
        }
        if (detailScroll > max) {
            detailScroll = max;
        }
        if (detailScroll < 0) {
            detailScroll = 0;
        }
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

    private QzoneShare.Source shareSource(final QzoneFeed feed, final int seq) {
        return new QzoneShare.Source() {
            public boolean isValid() {
                return detailMode && selected == feed && detailSeq == seq;
            }
        };
    }

    private void shareSelected() {
        final QzoneFeed feed = selected;
        if (feed == null || !feed.hasTid()) {
            ui.alert("这条动态没有可分享的编号");
            return;
        }
        final int epoch = session.connectionEpoch();
        final int shareSeq = detailSeq;
        Hashtable p = Api.params();
        p.put("tid", feed.tid);
        session.requestQzone("get_qzone_feed_detail", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch() || selected != feed
                                || detailSeq != shareSeq) {
                            return;
                        }
                        if (!ok) {
                            if (ui.isCurrent(QzoneScreen.this)) {
                                ui.alert(message == null ? "读取动态失败" : message);
                            }
                            return;
                        }
                        Hashtable h = Json.map(data);
                        final Object rawFeed = h == null ? null : h.get("feed");
                        if (rawFeed == null) {
                            if (ui.isCurrent(QzoneScreen.this)) {
                                ui.alert("动态详情为空");
                            }
                            return;
                        }
                        Hashtable p2 = Api.params();
                        p2.put("feed", rawFeed);
                        session.requestQzone("get_qzone_share_ark", p2, new Api.Result() {
                            public void onResult(final Object arkData, final boolean ok2,
                                    final String message2) {
                                postUi(new Runnable() {
                                    public void run() {
                                        if (epoch != session.connectionEpoch()
                                                || selected != feed || !detailMode
                                                || detailSeq != shareSeq
                                                || !ui.containsScreen(QzoneScreen.this)) {
                                            return;
                                        }
                                        if (!ok2) {
                                            if (ui.isCurrent(QzoneScreen.this)) {
                                                ui.alert(message2 == null ? "生成分享卡片失败" : message2);
                                            }
                                            return;
                                        }
                                        Hashtable a = Json.map(arkData);
                                        final String ark = Json.str(a, "ark");
                                        if (ark.length() == 0) {
                                            if (ui.isCurrent(QzoneScreen.this)) {
                                                ui.alert("分享卡片为空");
                                            }
                                            return;
                                        }
                                        if (Boolean.TRUE.equals(a.get("requires_confirmation"))) {
                                            if (ui.isCurrent(QzoneScreen.this)) {
                                                QzoneShare.askConfirm(QzoneScreen.this, ui,
                                                        session, Json.str(a, "notice"), ark, epoch,
                                                        shareSource(feed, shareSeq));
                                            }
                                            return;
                                        }
                                        if (ui.isCurrent(QzoneScreen.this)) {
                                            QzoneShare.confirmAndPick(QzoneScreen.this, ui,
                                                    session, ark, epoch, shareSource(feed, shareSeq));
                                        }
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
        final QzoneFeed feed = selected;
        if (feed == null || !feed.hasTid()) {
            ui.alert("这条动态没有可用编号");
            return;
        }
        final int epoch = session.connectionEpoch();
        Hashtable p = Api.params();
        p.put("tid", feed.tid);
        p.put("target_uin", new Long(feed.uin));
        p.put("abstime", new Long(feed.time));
        session.requestQzone("like_qzone", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch() || !detailMode
                                || selected != feed) {
                            return;
                        }
                        if (ok) {
                            if (feed.likeCount >= 0) {
                                feed.likeCount++;
                            }
                            if (ui.isCurrent(QzoneScreen.this)) {
                                ui.alert("已点赞");
                            }
                            repaint();
                        } else if (ui.isCurrent(QzoneScreen.this)) {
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
        p.put("user_id", new Long(c.uin));
        p.put("enable", Boolean.TRUE);
        final int epoch = session.connectionEpoch();
        session.requestQzone("set_qzone_ban", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch()) {
                            return;
                        }
                        if (ui.isCurrent(QzoneScreen.this)) {
                            ui.alert(ok ? "已拉黑该用户" : (message == null ? "操作失败" : message));
                        }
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

    /** 多于 3 张时在最后一张上标出剩余数量,不静默截断。 */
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
        if (ImageLoader.isFailed(url)) {
            // 失败冷却: 不保留 pending, 避免每次绘制都重发请求/重绘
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
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        pressY = py;
        pressScroll = detailMode ? detailScroll : scrollPx;
        pressIndex = -1;
        pressRefresh = false;
        pressMore = false;
        pressAction = -1;
        pressComment = null;
        pressDetailMore = false;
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
                for (int i = 0; i < 3; i++) {
                    int left = 9 + i * (bw + 9);
                    if (px >= left && px <= left + bw && py >= h - 37 && py <= h - 7) {
                        pressAction = i;
                        return;
                    }
                }
                return;
            }
            int ci = hitComment(py);
            if (ci >= 0 && ci < commentOwners.size()) {
                pressComment = (QzoneComment) commentOwners.elementAt(ci);
                return;
            }
            if (commentsMore && !commentPaging
                    && detailMoreTop >= 0 && py >= detailMoreTop && py < detailMoreTop + 44) {
                pressDetailMore = true;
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
        if (detailMode) {
            detailScroll = pressScroll + d;
            clampDetailScroll();
        } else {
            scrollPx = pressScroll + d;
            if (scrollPx < 0) {
                scrollPx = 0;
            }
        }
        repaint();
    }

    public void pointerReleased(int px, int py) {
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        if (!dragged) {
            if (pressRefresh) {
                if (detailMode) {
                    openDetail(selected);
                } else {
                    loadPage(true);
                }
            } else if (detailMode) {
                if (pressAction == 0) {
                    likeSelected();
                } else if (pressAction == 1) {
                    openComment(null);
                } else if (pressAction == 2) {
                    shareSelected();
                } else if (pressComment != null) {
                    menuComment = pressComment;
                    if (menuComment.uin > 0 && menuComment.uin == session.qq) {
                        openMenu(new String[] { "回复", "取消" });
                    } else {
                        openMenu(new String[] { "回复", "拉黑此人", "取消" });
                    }
                } else if (pressDetailMore) {
                    requestDetail(selected, comments.size(), false);
                }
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
        pressAction = -1;
        pressComment = null;
        pressDetailMore = false;
    }

    private void postUi(final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    if (ui.containsScreen(QzoneScreen.this)) {
                        r.run();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
