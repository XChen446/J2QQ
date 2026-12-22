package com.qq.client.ui;

import java.util.Enumeration;
import java.util.Vector;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Graphics;

import com.qq.client.QQMidlet;
import com.qq.client.Session;

/**
 * UI 管理器:唯一的全屏 Canvas。
 * 负责:界面栈(push/pop)、事件路由、光标闪烁、提示对话框、
 * 原生编辑器回调、会话事件分发。
 * 文本输入统一走系统输入框(点按输入框或按确定键均弹出),无自绘虚拟键盘。
 */
public class UIManager extends Canvas {

    public final Session session;
    private final QQMidlet midlet;
    private final Vector stack = new Vector();
    private Screen current;
    public boolean blink = true;

    // 提示对话框
    private String alertText = null;
    private Runnable alertConfirm;
    private Runnable alertCancel;
    private boolean alertHasCancel;
    private int alertButtonTop = -1;
    private boolean swallowPointerRelease;
    private int swallowKeyCode = Integer.MIN_VALUE;

    // 原生编辑器回写目标
    private Object editorTag = null;

    public UIManager(Display display, Session s) {
        session = s;
        midlet = s.getMidlet();
        try {
            setFullScreenMode(true);
        } catch (Exception e) {
            // 某些实现不支持全屏,忽略
        }
        startBlinkThread();
    }

    public QQMidlet getMidlet() {
        return midlet;
    }

    // ---------------- 界面栈 ----------------

    public void push(Screen s) {
        if (current != null) {
            current.onHide();
        }
        s.init(this);
        stack.addElement(s);
        current = s;
        current.onShow();
        repaint();
    }

    public void pop() {
        if (stack.size() <= 1) {
            return;
        }
        current.onHide();
        stack.removeElementAt(stack.size() - 1);
        current = (Screen) stack.lastElement();
        current.onShow();
        repaint();
    }

    /** 清空界面栈并以 s 作为新的根(登录/登出切换用) */
    public void reset(Screen s) {
        while (stack.size() > 0) {
            ((Screen) stack.lastElement()).onHide();
            stack.removeElementAt(stack.size() - 1);
        }
        current = s;
        s.init(this);
        stack.addElement(s);
        s.onShow();
        repaint();
    }

    public void popToRoot() {
        while (stack.size() > 1) {
            ((Screen) stack.lastElement()).onHide();
            stack.removeElementAt(stack.size() - 1);
        }
        current = (Screen) stack.lastElement();
        current.onShow();
        repaint();
    }

    public void back() {
        if (alertText != null) {
            dismissAlert(false);
            return;
        }
        if (current != null && current.onBack()) {
            return;
        }
        if (stack.size() <= 1) {
            return; // 根界面不弹栈
        }
        pop();
    }

    public boolean canGoBack() {
        return stack.size() > 1;
    }

    public Screen getCurrent() {
        return current;
    }

    /** 页面是否在栈顶。 */
    public boolean isCurrent(Screen screen) {
        return current == screen;
    }

    /** 页面是否仍在界面栈里(含被文件选择器盖住的下层聊天页)。 */
    public boolean containsScreen(Screen screen) {
        for (int i = 0; i < stack.size(); i++) {
            if (stack.elementAt(i) == screen) {
                return true;
            }
        }
        return current == screen;
    }

    /** 主动断网(例如切后台)时通知栈内页面，避免保留旧 busy 状态。 */
    public void onConnectionLost() {
        for (int i = 0; i < stack.size(); i++) {
            ((Screen) stack.elementAt(i)).onEvent(Session.EVT_BYE, "后台断开");
        }
        repaint();
    }

    /** 会话事件:先通知所有聊天窗口,再通知当前界面 */
    public void dispatchEvent(int evt, Object data) {
        if (evt == Session.EVT_BYE) {
            // 断线:通知栈内所有页面结算忙状态，只提示、不弹栈。
            for (int i = 0; i < stack.size(); i++) {
                ((Screen) stack.elementAt(i)).onEvent(evt, data);
            }
            alert("连接断开\n" + (data == null ? "" : String.valueOf(data))
                    + "\n正在自动重连…");
            repaint();
            return;
        }
        for (Enumeration e = session.chatsElements(); e.hasMoreElements();) {
            Screen s = (Screen) e.nextElement();
            s.onEvent(evt, data);
        }
        if (current != null) {
            current.onEvent(evt, data);
        }
        repaint();
    }

    // ---------------- 绘制 ----------------

    protected void paint(Graphics g) {
        g.setColor(UI.C_BG);
        g.fillRect(0, 0, getWidth(), getHeight());
        if (current != null) {
            current.paint(g);
            current.drawPopup(g);
        }
        if (alertText != null) {
            paintAlert(g);
        }
    }

    private void paintAlert(Graphics g) {
        int w = getWidth(), h = getHeight();
        g.setColor(0x9FB0BE);
        g.fillRect(0, 0, w, h);
        Vector lines = new Vector();
        UI.wrap(alertText, UI.F_MED, w - 80, lines);
        int lh = UI.F_MED.getHeight() + 4;
        int cardH = lines.size() * lh + 62;
        int cardW = w - 40;
        int cx = 20, cy = (h - cardH) / 2;
        g.setColor(0xFFFFFF);
        g.fillRoundRect(cx, cy, cardW, cardH, 12, 12);
        g.setColor(UI.C_CARD_BD);
        g.drawRoundRect(cx, cy, cardW - 1, cardH - 1, 12, 12);
        g.setFont(UI.F_TITLE);
        g.setColor(UI.C_TEXT);
        g.drawString("提示", cx + cardW / 2, cy + 10, Graphics.TOP | Graphics.HCENTER);
        g.setFont(UI.F_MED);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString((String) lines.elementAt(i), cx + cardW / 2, cy + 34 + i * lh,
                    Graphics.TOP | Graphics.HCENTER);
        }
        int bw = 80, by = cy + cardH - 32;
        if (alertHasCancel) {
            int bx = cx + cardW / 2 - bw - 6;
            g.setColor(0xE8EDF3);
            g.fillRoundRect(bx, by, bw, 24, 8, 8);
            g.setColor(UI.C_TEXT);
            g.setFont(UI.F_SMALL);
            g.drawString("取消", bx + bw / 2, by + (24 - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
            UI.fillVGradient(g, cx + cardW / 2 + 6, by, bw, 24, UI.C_ACCENT, UI.C_ACCENT_D);
            g.setColor(0xFFFFFF);
            g.drawString("确定", cx + cardW / 2 + 6 + bw / 2,
                    by + (24 - UI.F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
        } else {
            int bx = cx + (cardW - bw) / 2;
            UI.fillVGradient(g, bx, by, bw, 24, UI.C_ACCENT, UI.C_ACCENT_D);
            g.setColor(0xFFFFFF);
            g.setFont(UI.F_SMALL);
            g.drawString("确定", bx + bw / 2, by + (24 - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
        }
        alertButtonTop = by;
    }

    // ---------------- 事件 ----------------

    protected void keyPressed(int keyCode) {
        if (swallowKeyCode != Integer.MIN_VALUE) {
            if (keyCode == swallowKeyCode) {
                return;
            }
        }
        if (alertText != null) {
            if (keyCode == -7) {
                dismissAlert(false);
            } else if (keyCode == -6 || getGameAction(keyCode) == Canvas.FIRE) {
                swallowKeyCode = keyCode;
                dismissAlert(true);
            }
            return;
        }
        if (current != null) {
            current.keyPressed(keyCode);
        }
    }

    protected void keyRepeated(int keyCode) {
        if (swallowKeyCode != Integer.MIN_VALUE) {
            return;
        }
        keyPressed(keyCode);
    }

    protected void keyReleased(int keyCode) {
        if (keyCode == swallowKeyCode) {
            swallowKeyCode = Integer.MIN_VALUE;
        }
    }

    protected void pointerPressed(int x, int y) {
        if (alertText != null) {
            swallowPointerRelease = true;
            if (alertHasCancel && alertButtonTop > 0) {
                int bw = 80;
                int cardW = getWidth() - 40;
                int cx = 20;
                int cancelLeft = cx + cardW / 2 - bw - 6;
                int confirmLeft = cx + cardW / 2 + 6;
                int top = alertButtonTop;
                if (y >= top && y <= top + 24) {
                    if (x >= cancelLeft && x <= cancelLeft + bw) {
                        dismissAlert(false);
                        return;
                    }
                    if (x >= confirmLeft && x <= confirmLeft + bw) {
                        dismissAlert(true);
                        return;
                    }
                }
                dismissAlert(false);
            } else {
                // 首次绘制前或没有可点按钮时必须取消，不能把空白点击当成同意。
                dismissAlert(false);
            }
            return;
        }
        swallowPointerRelease = false;
        if (current != null) {
            current.pointerPressed(x, y);
        }
    }

    protected void pointerDragged(int x, int y) {
        if (alertText != null) {
            return;
        }
        if (current != null) {
            current.pointerDragged(x, y);
        }
    }

    protected void pointerReleased(int x, int y) {
        if (swallowPointerRelease) {
            swallowPointerRelease = false;
            return;
        }
        if (alertText != null) {
            return;
        }
        if (current != null) {
            current.pointerReleased(x, y);
        }
    }

    // ---------------- 其他 ----------------

    public void alert(String text) {
        if (current != null) {
            current.onAlert();
        }
        alertText = text;
        alertConfirm = null;
        alertCancel = null;
        alertHasCancel = false;
        alertButtonTop = -1;
        repaint();
    }

    /** 带确认/取消的提示框；取消或返回键走 onCancel。 */
    public void confirm(String text, Runnable onConfirm, Runnable onCancel) {
        if (current != null) {
            current.onAlert();
        }
        alertText = text;
        alertConfirm = onConfirm;
        alertCancel = onCancel;
        alertHasCancel = true;
        alertButtonTop = -1;
        repaint();
    }

    private void dismissAlert(boolean confirm) {
        Runnable c = confirm ? alertConfirm : alertCancel;
        alertText = null;
        alertConfirm = null;
        alertCancel = null;
        alertHasCancel = false;
        alertButtonTop = -1;
        if (c != null) {
            c.run();
        }
        repaint();
    }

    public void setEditorTag(Object tag) {
        editorTag = tag;
    }

    public void finishEditor(String value) {
        if (editorTag instanceof Field) {
            Field f = (Field) editorTag;
            f.setValue(value);
            f.enter(); // 触发 onEnter 回调(如说说发布)
        }
        editorTag = null;
        repaint();
    }

    private void startBlinkThread() {
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (true) {
                    try {
                        Thread.sleep(450);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (current != null && current.hasFocusedField() && alertText == null) {
                        blink = !blink;
                        repaint();
                    }
                }
            }
        });
        t.start();
    }
}
