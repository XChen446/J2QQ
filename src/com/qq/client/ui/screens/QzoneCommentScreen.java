package com.qq.client.ui.screens;

import java.util.Hashtable;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.model.QzoneComment;
import com.qq.client.model.QzoneFeed;
import com.qq.client.onebot.Api;
import com.qq.client.ui.Field;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 评论/回复空间说说。 */
public class QzoneCommentScreen extends Screen {

    public interface Listener {
        void onCommented();
    }

    private final QzoneFeed feed;
    private final QzoneComment parent;
    private final Listener listener;
    private Field content;
    private boolean sending;
    private int seenEpoch;
    private String status = "";

    public QzoneCommentScreen(QzoneFeed feed, QzoneComment parent, Listener listener) {
        this.feed = feed;
        this.parent = parent;
        this.listener = listener;
        title = parent == null ? "评论" : "回复";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        content = new Field("内容");
        content.showLabel = false;
        content.maxLen = 500;
        content.x = 12;
        content.y = UI.TITLE_H + 12;
        content.width = w - 24;
        content.height = 60;
        add(content);
        setFocus(content);
    }

    public void onShow() {
        int now = session.connectionEpoch();
        if (now != seenEpoch) {
            seenEpoch = now;
            sending = false;
        }
        repaint();
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_BYE) {
            sending = false;
            repaint();
        }
    }

    public void paint(Graphics g) {
        paintTitle(g);
        content.paint(g);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        if (parent != null) {
            g.drawString("回复 " + UI.cut(parent.name, 12), 16, UI.TITLE_H + 82,
                    Graphics.TOP | Graphics.LEFT);
            g.drawString(UI.cut(parent.content, 30), 16, UI.TITLE_H + 102,
                    Graphics.TOP | Graphics.LEFT);
        }
        if (status.length() > 0) {
            g.setColor(UI.C_RED);
            g.drawString(status, 16, UI.TITLE_H + 124, Graphics.TOP | Graphics.LEFT);
        }
        g.setColor(UI.C_ACCENT);
        int bw = 92;
        int bx = w - bw - 16;
        int by = h - 48;
        g.fillRoundRect(bx, by, bw, 34, 8, 8);
        g.setFont(UI.F_SMALL);
        g.setColor(0xFFFFFF);
        g.drawString(sending ? "发送中…" : "发送", bx + bw / 2,
                by + (34 - UI.F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
    }

    public void pointerPressed(int px, int py) {
        if (py < UI.TITLE_H) {
            if (px < 30) {
                if (!onBack()) {
                    ui.back();
                }
            }
            return;
        }
        if (py >= h - 48 && py <= h - 14 && px >= w - 112) {
            send();
            return;
        }
        super.pointerPressed(px, py);
    }

    public boolean onBack() {
        return false;
    }

    private void send() {
        if (sending) {
            return;
        }
        String text = content.value == null ? "" : content.value.trim();
        if (text.length() == 0) {
            ui.alert("评论内容不能为空");
            return;
        }
        if (feed == null || !feed.hasTid()) {
            ui.alert("这条动态没有可评论的编号");
            return;
        }
        sending = true;
        status = "";
        repaint();
        final int epoch = session.connectionEpoch();
        Hashtable p = Api.params();
        p.put("tid", feed.tid);
        p.put("target_uin", new Long(feed.uin));
        p.put("content", text);
        if (parent != null) {
            if (parent.parentCommentId.length() > 0) {
                p.put("comment_id", parent.parentCommentId);
                p.put("comment_uin", new Long(parent.parentCommentUin));
                p.put("reply_uin", new Long(parent.uin));
                p.put("reply_name", parent.name == null ? "" : parent.name);
            } else if (parent.commentId.length() > 0) {
                p.put("comment_id", parent.commentId);
                p.put("comment_uin", new Long(parent.uin));
            }
        }
        session.requestQzone("comment_qzone", p, new Api.Result() {
            public void onResult(final Object data, final boolean ok, final String message) {
                postUi(new Runnable() {
                    public void run() {
                        if (epoch != session.connectionEpoch()
                                || !ui.containsScreen(QzoneCommentScreen.this)) {
                            return;
                        }
                        sending = false;
                        if (!ok) {
                            status = message == null ? "评论失败" : message;
                            repaint();
                            return;
                        }
                        if (listener != null) {
                            listener.onCommented();
                        }
                        if (ui.isCurrent(QzoneCommentScreen.this)) {
                            ui.back();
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
                    r.run();
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
