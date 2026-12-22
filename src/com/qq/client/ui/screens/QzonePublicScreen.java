package com.qq.client.ui.screens;

import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Graphics;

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
    private boolean loading;
    private String error = "";
    private String cursor;
    private boolean hasMore;
    private int scrollPx;
    private int pressY = -1;
    private int pressScroll;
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

    public boolean onBack() {
        return false;
    }

    private void loadCapabilities() {
        loading = true;
        error = "";
        repaint();
        session.requestQzone("get_qzone_public_capabilities", Api.params(), new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (!ok) {
                            loading = false;
                            error = message == null ? "当前账号没有空友爱看能力" : message;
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
        loading = true;
        if (reset) {
            feeds.removeAllElements();
            cursor = null;
        }
        repaint();
        Hashtable p = Api.params();
        if (!reset && cursor != null && cursor.length() > 0) {
            p.put("cursor", cursor);
        }
        session.requestQzone(homeMode ? "get_qzone_home_feeds" : "get_qzone_public_feeds", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        loading = false;
                        if (!ok) {
                            error = message == null ? "推荐流加载失败" : message;
                            repaint();
                            return;
                        }
                        Vector page = QzoneParser.parseRawFeeds(data);
                        for (int i = 0; i < page.size(); i++) {
                            feeds.addElement(page.elementAt(i));
                        }
                        Hashtable d = com.qq.client.net.Json.map(data);
                        hasMore = Boolean.TRUE.equals(d.get("has_more"));
                        cursor = com.qq.client.net.Json.str(d, "next_cursor");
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
            g.drawString("加载中…", w / 2, h - 26, Graphics.TOP | Graphics.HCENTER);
        } else if (error.length() > 0) {
            g.setColor(UI.C_RED);
            g.setFont(UI.F_SMALL);
            g.drawString(UI.cut(error, 30), w / 2, h - 26, Graphics.TOP | Graphics.HCENTER);
        } else if (hasMore) {
            g.setColor(UI.C_ACCENT);
            g.setFont(UI.F_SMALL);
            g.drawString("加载更多", w / 2, y + 6, Graphics.TOP | Graphics.HCENTER);
        }
        drawPopup(g);
    }

    public void pointerPressed(int px, int py) {
        pressY = py;
        pressScroll = scrollPx;
        if (py < UI.TITLE_H) {
            if (px < 30) {
                if (!onBack()) {
                    ui.back();
                }
            }
            return;
        }
        int index = (int) ((py - (UI.TITLE_H + 26) + scrollPx) / 50);
        if (index >= 0 && index < feeds.size()) {
            menuFeed = (QzoneRawFeed) feeds.elementAt(index);
            if (homeMode) {
                openMenu(new String[] { "分享到聊天", "取消" });
            } else {
                openMenu(new String[] { "推", "赞", "关注", "取消" });
            }
        }
    }

    public void pointerDragged(int px, int py) {
        if (pressY < 0) {
            return;
        }
        scrollPx = pressScroll + (pressY - py);
        if (scrollPx < 0) {
            scrollPx = 0;
        }
        repaint();
    }

    public void pointerReleased(int px, int py) {
        pressY = -1;
        if (!hasPopup() && py >= h - 40) {
            loadFeeds(false);
        }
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
        session.requestQzone(action, p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        ui.alert(ok ? "操作成功" : (message == null ? "操作失败" : message));
                    }
                });
            }
        });
    }

    private void shareFeed(QzoneRawFeed feed) {
        if (feed == null || feed.raw == null) {
            return;
        }
        Hashtable p = Api.params();
        p.put("feed", feed.raw);
        session.requestQzone("get_qzone_share_ark", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (!ok) {
                            ui.alert(message == null ? "生成分享卡片失败" : message);
                            return;
                        }
                        Hashtable h = com.qq.client.net.Json.map(data);
                        final String ark = com.qq.client.net.Json.str(h, "ark");
                        if (ark.length() == 0) {
                            ui.alert("分享卡片为空");
                            return;
                        }
                        if (Boolean.TRUE.equals(h.get("requires_confirmation"))) {
                            String notice = com.qq.client.net.Json.str(h, "notice");
                            ui.alert(notice.length() == 0 ? "协议端要求确认后才能分享" : notice);
                            return;
                        }
                        ui.push(new ForwardPickerScreen(new ForwardPickerScreen.Listener() {
                            public void onPick(String key) {
                                session.sendRawSegments(key, Segment.jsonSegment(ark),
                                        new Api.Result() {
                                            public void onResult(Object sent, final boolean ok2,
                                                    final String message2) {
                                                postUi(new Runnable() {
                                                    public void run() {
                                                        ui.alert(ok2 ? "分享卡片已发送"
                                                                : (message2 == null ? "发送失败" : message2));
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
