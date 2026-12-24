package com.qq.client.ui.screens;

import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.model.QzoneRawFeed;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.QzoneParser;
import com.qq.client.onebot.Segment;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 空友爱看推荐流的最小可用子集:能力检查、原始 feed 列表、推/赞/关注。 */
public class QzonePublicScreen extends Screen {

    private final Vector feeds = new Vector();
    private final boolean homeMode;
    private boolean active;
    private int seenEpoch;
    private boolean loading;
    private String error = "";
    private String cursor;
    private boolean hasMore;
    private int scrollPx;
    private int pressY = -1;
    private int pressScroll;
    private int pressIndex = -1;
    private boolean pressMore;
    private boolean pressRetry;
    private int retryTop = -1;
    private boolean dragged;
    private String responseError = "";
    private QzoneRawFeed menuFeed;

    public QzonePublicScreen() {
        this(false);
    }

    public QzonePublicScreen(boolean homeMode) {
        this.homeMode = homeMode;
        title = homeMode ? "主页动态" : "空友爱看";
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
        if (feeds.size() == 0 && !loading) {
            if (homeMode) {
                loadFeeds(true);
            } else {
                loadCapabilities();
            }
        }
    }

    public void onHide() {
        active = false;
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_BYE) {
            loading = false;
            if (feeds.size() == 0) {
                error = "连接已断开，点按重试";
            }
            repaint();
        }
    }

    public boolean onBack() {
        return false;
    }

    private void loadCapabilities() {
        if (loading) {
            return;
        }
        loading = true;
        error = "";
        repaint();
        session.requestQzone("get_qzone_public_capabilities", Api.params(), new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        loading = false;
                        if (!ok) {
                            error = message == null
                                    ? "当前账号没有空友爱看能力" : message;
                            repaint();
                            return;
                        }
                        loadFeeds(true);
                    }
                });
            }
        });
    }

    private void loadFeeds(final boolean reset) {
        if (loading) {
            return;
        }
        if (!reset && (!hasMore || cursor == null || cursor.length() == 0)) {
            return;
        }
        loading = true;
        responseError = "";
        if (reset) {
            feeds.removeAllElements();
            cursor = null;
            hasMore = false;
        }
        repaint();
        final int epoch = session.connectionEpoch();
        final String requestCursor = reset ? null : cursor;
        Hashtable p = Api.params();
        if (requestCursor != null && requestCursor.length() > 0) {
            p.put("cursor", requestCursor);
        }
        session.requestQzone(homeMode ? "get_qzone_home_feeds" : "get_qzone_public_feeds", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch()) {
                            return;
                        }
                        loading = false;
                        if (!ok) {
                            error = message == null ? "推荐流加载失败" : message;
                            repaint();
                            return;
                        }
                        Hashtable d = com.qq.client.net.Json.map(data);
                        if (d == null || com.qq.client.net.Json.vec(d, "feeds") == null) {
                            error = "协议响应异常：缺少 feeds";
                            repaint();
                            return;
                        }
                        Vector page = QzoneParser.parseRawFeeds(d);
                        for (int i = 0; i < page.size(); i++) {
                            feeds.addElement(page.elementAt(i));
                        }
                        String next = com.qq.client.net.Json.str(d, "next_cursor");
                        boolean more = Boolean.TRUE.equals(d.get("has_more"))
                                && next.length() > 0 && !next.equals(requestCursor);
                        hasMore = more;
                        cursor = next;
                        error = feeds.size() == 0 ? "暂无推荐动态" : "";
                        repaint();
                    }
                });
            }
        });
    }

    public void paint(Graphics g) {
        paintTitle(g);
        int top = UI.TITLE_H + 4;
        int bottom = h - 4;
        int y = top - scrollPx;
        retryTop = -1;
        g.clipRect(2, top, w - 4, bottom - top);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString(homeMode ? "主页原始 feed 子集:显示作者与句柄,可生成分享卡片"
                : "原始推荐 feed 子集:显示作者与句柄,操作由协议端判定权限", 14, y,
                Graphics.TOP | Graphics.LEFT);
        y += 22;
        for (int i = 0; i < feeds.size(); i++) {
            QzoneRawFeed f = (QzoneRawFeed) feeds.elementAt(i);
            g.setColor(UI.C_TEXT);
            g.setFont(UI.F_MED);
            g.drawString(UI.cut(f.nick.length() == 0 ? Long.toString(f.uin) : f.nick, 16),
                    16, y + 8, Graphics.TOP | Graphics.LEFT);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString("feed " + UI.cut(f.feedId, 18), 16, y + 28,
                    Graphics.TOP | Graphics.LEFT);
            g.setColor(UI.C_LINE);
            g.drawLine(14, y + 44, w - 14, y + 44);
            y += 50;
        }
        if (loading) {
            g.setColor(UI.C_DIM);
            g.setFont(UI.F_SMALL);
            g.drawString("加载中…", w / 2, y + 6, Graphics.TOP | Graphics.HCENTER);
        } else if (error.length() > 0) {
            retryTop = y;
            g.setColor(UI.C_RED);
            g.setFont(UI.F_SMALL);
            g.drawString(UI.cut(error, 26) + "  点按重试", w / 2, y + 6,
                    Graphics.TOP | Graphics.HCENTER);
        } else if (hasMore) {
            g.setColor(UI.C_ACCENT);
            g.setFont(UI.F_SMALL);
            g.drawString("加载更多", w / 2, y + 6, Graphics.TOP | Graphics.HCENTER);
        }
        g.setClip(0, 0, w, h);
        drawPopup(g);
    }

    private int publicContentHeight() {
        int h0 = 22 + feeds.size() * 50 + 30;
        return h0;
    }

    public void pointerPressed(int px, int py) {
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        pressY = py;
        pressScroll = scrollPx;
        pressIndex = -1;
        pressMore = false;
        pressRetry = false;
        dragged = false;
        if (py < UI.TITLE_H) {
            if (px < 30) {
                if (!onBack()) {
                    ui.back();
                }
            }
            return;
        }
        if (feeds.size() == 0 && retryTop >= 0 && py >= retryTop
                && py < retryTop + 40) {
            pressRetry = true;
            return;
        }
        int top = UI.TITLE_H + 4;
        int y = top + 22 - scrollPx;
        for (int i = 0; i < feeds.size(); i++) {
            if (py >= y && py < y + 50) {
                pressIndex = i;
                return;
            }
            y += 50;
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
        int max = publicContentHeight() - (h - 4 - (UI.TITLE_H + 4));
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
            if (pressRetry) {
                if (homeMode) {
                    loadFeeds(true);
                } else {
                    loadCapabilities();
                }
            } else if (pressMore) {
                loadFeeds(false);
            } else if (pressIndex >= 0 && pressIndex < feeds.size()) {
                menuFeed = (QzoneRawFeed) feeds.elementAt(pressIndex);
                if (homeMode) {
                    openMenu(new String[] { "分享到聊天", "取消" });
                } else {
                    openMenu(new String[] { "推", "赞", "关注", "取消" });
                }
            }
        }
        pressY = -1;
        pressIndex = -1;
        pressMore = false;
        pressRetry = false;
    }

    protected void menuSelected(int index, String label) {
        if (menuFeed == null) {
            return;
        }
        if (homeMode) {
            QzoneRawFeed f = menuFeed;
            menuFeed = null;
            if (index == 0) {
                shareFeed(f);
            }
            return;
        }
        if (index == 3) {
            menuFeed = null;
            return;
        }
        String action = index == 0 ? "set_qzone_public_upvote"
                : (index == 1 ? "set_qzone_public_like" : "set_qzone_public_follow");
        Hashtable p = Api.params();
        p.put("feed", menuFeed.raw);
        p.put("enable", Boolean.TRUE);
        final QzoneRawFeed f = menuFeed;
        menuFeed = null;
        final int epoch = session.connectionEpoch();
        session.requestQzone(action, p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch()) {
                            return;
                        }
                        if (ui.isCurrent(QzonePublicScreen.this)) {
                            ui.alert(ok ? "操作成功" : (message == null ? "操作失败" : message));
                        }
                    }
                });
            }
        });
    }

    private QzoneShare.Source shareSource() {
        return new QzoneShare.Source() {
            public boolean isValid() {
                return ui.containsScreen(QzonePublicScreen.this);
            }
        };
    }

    private void shareFeed(final QzoneRawFeed feed) {
        if (feed == null || feed.raw == null) {
            return;
        }
        final int epoch = session.connectionEpoch();
        Hashtable p = Api.params();
        p.put("feed", feed.raw);
        session.requestQzone("get_qzone_share_ark", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch()
                                || !ui.containsScreen(QzonePublicScreen.this)) {
                            return;
                        }
                        if (!ok) {
                            if (ui.isCurrent(QzonePublicScreen.this)) {
                                ui.alert(message == null ? "生成分享卡片失败" : message);
                            }
                            return;
                        }
                        Hashtable h = com.qq.client.net.Json.map(data);
                        final String ark = com.qq.client.net.Json.str(h, "ark");
                        if (ark.length() == 0) {
                            if (ui.isCurrent(QzonePublicScreen.this)) {
                                ui.alert("分享卡片为空");
                            }
                            return;
                        }
                        if (ui.isCurrent(QzonePublicScreen.this)) {
                            if (Boolean.TRUE.equals(h.get("requires_confirmation"))) {
                                QzoneShare.askConfirm(QzonePublicScreen.this, ui, session,
                                        com.qq.client.net.Json.str(h, "notice"), ark, epoch,
                                        shareSource());
                            } else {
                                QzoneShare.confirmAndPick(QzonePublicScreen.this, ui, session,
                                        ark, epoch, shareSource());
                            }
                        }
                    }
                });
            }
        });
    }

    private void postUi(final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    if (ui.containsScreen(QzonePublicScreen.this)) {
                        r.run();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
