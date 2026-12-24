package com.qq.client.ui;

import java.util.Vector;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.TextField;

import com.qq.client.Session;

/**
 * 界面基类:持有 UIManager 引用,负责控件注册、焦点遍历、
 * 按键/触屏事件路由、弹出菜单。
 */
public abstract class Screen {

    protected UIManager ui;
    protected Session session;
    protected int w;
    protected int h;
    protected boolean laidOut = false;

    public String title = "";

    private final Vector focusables = new Vector(); // Widget
    private Widget focused;
    private ListView popup;
    private ListView dragList;

    public void init(UIManager u) {
        ui = u;
        session = u.session;
        w = ui.getWidth();
        h = ui.getHeight();
    }

    public abstract void paint(Graphics g);

    public void onShow() {
    }

    public void onHide() {
    }

    /** 会话事件(在 UI 线程调用) */
    public void onEvent(int evt, Object data) {
    }

    /** 全局提示接管输入时，底层页面取消未完成的手势。 */
    public void onAlert() {
    }

    /** 返回 true 表示本界面已处理返回键(不再弹栈) */
    public boolean onBack() {
        return false;
    }

    /** 左软键 */
    public void onSoft1() {
    }

    public void repaint() {
        if (ui != null) {
            ui.repaint();
        }
    }

    // ---------------- 控件 ----------------

    public void add(Widget wd) {
        wd.screen = this;
        focusables.addElement(wd);
        if (focused == null) {
            focused = wd;
        }
    }

    public void setFocus(Widget wd) {
        focused = wd;
    }

    public Widget getFocused() {
        return focused;
    }

    public boolean hasFocusedField() {
        return focused instanceof Field;
    }

    // ---------------- 标题与软键 ----------------

    protected void paintTitle(Graphics g) {
        UI.drawHeader(g, w, title, ui.canGoBack(), null);
    }

    protected void paintSoftbar(Graphics g, String left, String right) {
        UI.drawSoftbar(g, w, h, left, right);
    }

    // ---------------- 弹出菜单 ----------------

    protected void openMenu(String[] labels) {
        popup = new ListView();
        popup.screen = this;
        popup.setRowHeight(30);
        for (int i = 0; i < labels.length; i++) {
            popup.addItem(labels[i], null, -1, 0, null);
        }
        int ph = Math.min(labels.length * 30 + 6, h - 60);
        popup.x = 14;
        popup.width = w - 28;
        popup.y = (h - ph) / 2;
        popup.height = ph;
        popup.onSelect = new Runnable() {
            public void run() {
                int idx = popup.getSelIndex();
                String label = popup.getSelected() == null ? "" : popup.getSelected().text;
                popup = null;
                menuSelected(idx, label);
                repaint();
            }
        };
        popup.setSelected(0);
        repaint();
    }

    /** 弹出菜单被选中 */
    protected void menuSelected(int index, String label) {
    }

    protected void closePopup() {
        popup = null;
        repaint();
    }

    public boolean hasPopup() {
        return popup != null;
    }

    /** 由 UIManager 在界面绘制完后调用,画弹出菜单 */
    public void drawPopup(Graphics g) {
        if (popup == null) {
            return;
        }
        g.setColor(0xB9C6D2);
        g.fillRoundRect(popup.x + 2, popup.y + 3, popup.width, popup.height, 10, 10);
        popup.paint(g);
    }

    // ---------------- 按键 ----------------

    public void keyPressed(int keyCode) {
        if (popup != null) {
            popupKeys(keyCode);
            return;
        }
        if (keyCode == -6) { // 左软键
            onSoft1();
            return;
        }
        if (keyCode == -7) { // 右软键
            if (!onBack()) {
                ui.back();
            }
            return;
        }
        int ga = ui.getGameAction(keyCode);
        if (focused instanceof ListView) {
            ListView lv = (ListView) focused;
            if (ga == Canvas.UP) {
                lv.moveSel(-1);
                return;
            }
            if (ga == Canvas.DOWN) {
                lv.moveSel(1);
                return;
            }
            if (ga == Canvas.FIRE) {
                lv.keyFired();
                return;
            }
            if (ga == Canvas.LEFT || ga == Canvas.RIGHT) {
                moveFocus(ga == Canvas.RIGHT ? 1 : -1);
                return;
            }
        }
        if (ga == Canvas.UP || ga == Canvas.LEFT) {
            moveFocus(-1);
            return;
        }
        if (ga == Canvas.DOWN || ga == Canvas.RIGHT) {
            moveFocus(1);
            return;
        }
        if (ga == Canvas.FIRE) {
            fire();
            return;
        }
        handleChar(keyCode);
    }

    private void popupKeys(int keyCode) {
        if (keyCode == -6 || keyCode == -7) {
            closePopup();
            return;
        }
        int ga = ui.getGameAction(keyCode);
        if (ga == Canvas.UP) {
            popup.moveSel(-1);
        } else if (ga == Canvas.DOWN) {
            popup.moveSel(1);
        } else if (ga == Canvas.FIRE) {
            popup.keyFired();
        }
    }

    protected void moveFocus(int d) {
        int n = focusables.size();
        if (n == 0) {
            return;
        }
        int idx = focusables.indexOf(focused);
        if (idx < 0) {
            idx = 0;
        }
        for (int i = 1; i <= n; i++) {
            int j = ((idx + d * i) % n + n) % n;
            Widget wd = (Widget) focusables.elementAt(j);
            if (wd.visible) {
                focused = wd;
                repaint();
                return;
            }
        }
    }

    protected void fire() {
        if (focused == null) {
            return;
        }
        if (focused instanceof Field) {
            Field f = (Field) focused;
            if (f.openNativeOnFire) {
                ui.getMidlet().openEditor(f.label, f.value, f.maxLen,
                        f.secret ? TextField.PASSWORD : TextField.ANY, f);
            } else {
                f.enter();
            }
        } else {
            focused.keyFired();
        }
    }

    protected void handleChar(int keyCode) {
        if (focused instanceof Field) {
            Field f = (Field) focused;
            if (keyCode == 8 || keyCode == -8) { // 退格
                f.backspace();
            } else if (keyCode == 10) { // 回车
                f.enter();
            } else if (keyCode >= ' ' && keyCode <= 0x7E) {
                f.insertChar((char) keyCode);
                repaint();
            }
        }
    }

    // ---------------- 触屏 ----------------

    public void pointerPressed(int px, int py) {
        if (popup != null) {
            if (popup.pointerHit(px, py)) {
                popup.handlePointer(px, py);
                dragList = popup;
            } else {
                closePopup();
            }
            return;
        }
        if (py < UI.TITLE_H && px < 30) { // 标题栏返回箭头
            ui.back();
            return;
        }
        for (int i = focusables.size() - 1; i >= 0; i--) {
            Widget wd = (Widget) focusables.elementAt(i);
            if (wd.visible && wd.pointerHit(px, py)) {
                setFocus(wd);
                if (wd instanceof Field) {
                    // 点按输入框:直接弹系统输入框(无自绘虚拟键盘)
                    Field f = (Field) wd;
                    ui.getMidlet().openEditor(f.label, f.value, f.maxLen,
                            f.secret ? TextField.PASSWORD : TextField.ANY, f);
                } else if (wd instanceof ListView) {
                    if (wd.handlePointer(px, py)) {
                        dragList = (ListView) wd;
                    }
                } else {
                    wd.handlePointer(px, py);
                }
                repaint();
                return;
            }
        }
    }

    public void pointerDragged(int px, int py) {
        if (dragList != null) {
            dragList.drag(px, py);
        }
    }

    public void pointerReleased(int px, int py) {
        if (dragList != null) {
            dragList.release(px, py);
            dragList = null;
        }
    }
}
