package com.qq.client.ui;

import javax.microedition.lcdui.Graphics;

/** 所有界面控件的基类 */
public abstract class Widget {

    public int x;
    public int y;
    public int width;
    public int height;
    public boolean visible = true;
    public Screen screen; // 由 Screen.add 自动设置

    public abstract void paint(Graphics g);

    public boolean pointerHit(int px, int py) {
        return visible && px >= x && px < x + width && py >= y && py < y + height;
    }

    /** 触屏点击;返回 true 表示已消费该事件 */
    public boolean handlePointer(int px, int py) {
        return false;
    }

    /** 按键(方向键确定/拨号键)激活 */
    public void keyFired() {
    }

    protected void repaint() {
        if (screen != null) {
            screen.repaint();
        }
    }
}
