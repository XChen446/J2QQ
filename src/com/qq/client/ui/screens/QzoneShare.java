package com.qq.client.ui.screens;

import com.qq.client.Session;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.Segment;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UIManager;

/** 空间分享卡片的确认与目标选择流程。 */
public final class QzoneShare {

    private QzoneShare() {
    }

    public static void confirmAndPick(final Screen owner, final UIManager ui,
            final Session session, final String ark, final int epoch) {
        if (ark == null || ark.length() == 0) {
            return;
        }
        ui.push(new ForwardPickerScreen(new ForwardPickerScreen.Listener() {
            public void onPick(String key) {
                if (epoch != session.connectionEpoch()) {
                    return;
                }
                session.sendRawSegments(key, Segment.jsonSegment(ark), new Api.Result() {
                    public void onResult(Object sent, final boolean ok, final String message) {
                        postUi(ui, new Runnable() {
                            public void run() {
                                if (epoch == session.connectionEpoch() && ui.containsScreen(owner)) {
                                    ui.alert(ok ? "分享卡片已发送"
                                            : (message == null ? "发送失败" : message));
                                }
                            }
                        });
                    }
                });
            }
        }));
    }

    public static void askConfirm(final Screen owner, final UIManager ui,
            final Session session, final String notice, final String ark, final int epoch) {
        String text = notice == null || notice.length() == 0
                ? "协议端要求确认后才能分享，继续发送？" : notice;
        ui.confirm(text, new Runnable() {
            public void run() {
                if (epoch != session.connectionEpoch() || !ui.isCurrent(owner)) {
                    return;
                }
                confirmAndPick(owner, ui, session, ark, epoch);
            }
        }, null);
    }

    private static void postUi(final UIManager ui, final Runnable r) {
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
