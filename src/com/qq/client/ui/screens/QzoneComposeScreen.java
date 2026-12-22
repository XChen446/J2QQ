package com.qq.client.ui.screens;

import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.net.Base64;
import com.qq.client.onebot.Api;
import com.qq.client.ui.Field;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 发空间说说:文字 + 从本机相册选图 + 可见范围(只做 1/4/64)。 */
public class QzoneComposeScreen extends Screen {

    public interface Listener {
        void onPosted();
    }

    private static final String[] PRIVACY = { "所有人可见", "好友可见", "仅自己可见" };
    private static final int[] RIGHTS = { 1, 4, 64 };
    private static final int MAX_TOTAL_BYTES = 2 * 1024 * 1024;

    private final Listener listener;
    private final Vector images = new Vector(); // byte[]
    private Field content;
    private int privacyIndex = 2;
    private boolean publishing;
    private int publishSeq;
    private int seenEpoch;
    private String status = "";

    public QzoneComposeScreen(Listener listener) {
        this.listener = listener;
        title = "发说说";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        content = new Field("内容");
        content.showLabel = false;
        content.maxLen = 1000;
        content.openNativeOnFire = true;
        content.x = 12;
        content.y = UI.TITLE_H + 12;
        content.width = w - 24;
        content.height = 64;
        add(content);
        setFocus(content);
    }

    public void onShow() {
        int now = session.connectionEpoch();
        if (now != seenEpoch) {
            seenEpoch = now;
            publishing = false;
        }
        setFocus(content);
        repaint();
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_BYE) {
            publishing = false;
            repaint();
        }
    }

    public void paint(Graphics g) {
        paintTitle(g);
        content.paint(g);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        g.drawString("可见范围: " + PRIVACY[privacyIndex] + "  (点按切换)",
                16, UI.TITLE_H + 86, Graphics.TOP | Graphics.LEFT);
        g.drawString("图片: " + images.size() + " 张", 16, UI.TITLE_H + 108,
                Graphics.TOP | Graphics.LEFT);
        if (status.length() > 0) {
            g.setColor(UI.C_RED);
            g.drawString(status, 16, UI.TITLE_H + 130, Graphics.TOP | Graphics.LEFT);
        }
        drawButton(g, 16, h - 48, (w - 48) / 2, "从相册选图", false);
        drawButton(g, w / 2 + 8, h - 48, (w - 48) / 2,
                publishing ? "发布中…" : "发布", true);
    }

    private void drawButton(Graphics g, int x, int y, int bw, String label, boolean primary) {
        g.setColor(primary ? UI.C_ACCENT : 0xE8EDF3);
        g.fillRoundRect(x, y, bw, 34, 8, 8);
        g.setFont(UI.F_SMALL);
        g.setColor(primary ? 0xFFFFFF : UI.C_TEXT);
        g.drawString(label, x + bw / 2, y + (34 - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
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
        if (py >= UI.TITLE_H + 82 && py <= UI.TITLE_H + 100) {
            if (publishing) {
                return;
            }
            privacyIndex = (privacyIndex + 1) % RIGHTS.length;
            repaint();
            return;
        }
        if (py >= h - 48 && py <= h - 14) {
            if (px < w / 2) {
                chooseImage();
            } else {
                publish();
            }
            return;
        }
        super.pointerPressed(px, py);
    }

    public boolean onBack() {
        return false;
    }

    private void chooseImage() {
        if (publishing) {
            return;
        }
        if (images.size() >= 9) {
            ui.alert("最多 9 张图片");
            return;
        }
        ui.push(new PickerScreen(new PickerScreen.Callback() {
            public void onPicked(byte[] data, String name) {
                if (data == null || data.length == 0) {
                    return;
                }
                int total = 0;
                for (int i = 0; i < images.size(); i++) {
                    total += ((byte[]) images.elementAt(i)).length;
                }
                if (total + data.length > MAX_TOTAL_BYTES) {
                    ui.alert("图片总大小超过 2MB，请减少图片或换更小的图");
                    return;
                }
                images.addElement(data);
                status = "";
                repaint();
            }
        }));
    }

    private void publish() {
        if (publishing) {
            return;
        }
        String text = content.value == null ? "" : content.value.trim();
        if (text.length() == 0) {
            ui.alert("说说正文不能为空");
            return;
        }
        if (text.length() > 1000) {
            text = text.substring(0, 1000);
        }
        publishing = true;
        status = "";
        repaint();
        final int epoch = session.connectionEpoch();
        final int mine = ++publishSeq;
        final Object connToken = session.qzoneConnectionToken();
        final String textFinal = text;
        final int rightFinal = RIGHTS[privacyIndex];
        // 图片编码移到工作线程，避免在 UI 线程整批 Base64。
        final Vector snapshot = new Vector();
        for (int i = 0; i < images.size(); i++) {
            snapshot.addElement(images.elementAt(i));
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                final Hashtable p;
                try {
                    p = Api.params();
                    p.put("content", textFinal);
                    p.put("ugc_right", new Integer(rightFinal));
                    if (snapshot.size() > 0) {
                        Vector list = new Vector();
                        for (int i = 0; i < snapshot.size(); i++) {
                            byte[] data = (byte[]) snapshot.elementAt(i);
                            list.addElement("base64://" + Base64.encode(data));
                        }
                        p.put("images", list);
                    }
                } catch (Throwable t) {
                    postUi(new Runnable() {
                        public void run() {
                            if (mine == publishSeq
                                    && ui.containsScreen(QzoneComposeScreen.this)) {
                                publishing = false;
                                status = "图片编码失败，请减少图片后重试";
                                repaint();
                            }
                        }
                    });
                    return;
                }
                postUi(new Runnable() {
                    public void run() {
                        if (mine != publishSeq) {
                            return;
                        }
                        if (epoch != session.connectionEpoch()
                                || !ui.containsScreen(QzoneComposeScreen.this)) {
                            publishing = false;
                            return;
                        }
                        // 真正的入队/JSON 序列化/写网络在后台线程；UI 线程只做页面校验。
                        new Thread(new Runnable() {
                            public void run() {
                                session.requestQzoneBound("send_qzone_msg", p, connToken, epoch,
                                        new Api.Result() {
                                    public void onResult(final Object data, final boolean ok,
                                            final String message) {
                                        postUi(new Runnable() {
                                            public void run() {
                                                if (mine != publishSeq
                                                        || epoch != session.connectionEpoch()
                                                        || !ui.containsScreen(
                                                                QzoneComposeScreen.this)) {
                                                    return;
                                                }
                                                publishing = false;
                                                if (!ok) {
                                                    status = message == null
                                                            ? "发布失败" : message;
                                                    repaint();
                                                    return;
                                                }
                                                if (listener != null) {
                                                    listener.onPosted();
                                                }
                                                if (ui.isCurrent(QzoneComposeScreen.this)) {
                                                    ui.back();
                                                }
                                            }
                                        });
                                    }
                                });
                            }
                        }).start();
                    }
                });
            }
        });
        t.start();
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
