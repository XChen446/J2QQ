package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;

import com.qq.client.net.FileUtil;
import com.qq.client.ui.ListView;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 从手机存储选择图片并回传字节(相册/文件目录浏览) */
public class PickerScreen extends Screen {

    public interface Callback {
        void onPicked(byte[] data, String name);
    }

    private static final int MAX_BYTES = 900 * 1024;

    private final Callback cb;
    private final ListView list = new ListView();
    private String curDir = null;

    public PickerScreen(Callback cb) {
        this.cb = cb;
        title = "选择图片";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        list.x = 8;
        list.y = UI.TITLE_H + 8;
        list.width = w - 16;
        list.height = h - list.y - 28;
        list.setRowHeight(46);
        list.onSelect = new Runnable() {
            public void run() {
                openSelected();
            }
        };
        add(list);
        setFocus(list);
        fillShortcuts();
    }

    private void fillShortcuts() {
        curDir = null;
        list.clear();
        list.emptyText = "没有找到可用的图片目录";
        for (int i = 0; i < FileUtil.SHORTCUTS.length; i++) {
            String url = FileUtil.SHORTCUTS[i];
            if (FileUtil.exists(url)) {
                list.addItem(pretty(url), null, UI.C_ACCENT, 0, url);
            }
        }
        repaint();
    }

    private void openDir(String url) {
        curDir = url;
        Vector v = FileUtil.list(url);
        list.clear();
        list.addItem(".. 上级目录", null, UI.C_DIM, 0, "UP");
        list.emptyText = "此目录没有图片";
        for (int i = 0; i < v.size(); i++) {
            String[] e = (String[]) v.elementAt(i);
            boolean dir = e[2].equals("1");
            list.addItem(e[0], dir ? "文件夹" : null, dir ? UI.C_AWAY : UI.C_ACCENT, 0, e[1]);
        }
        repaint();
    }

    private void openSelected() {
        ListView.Item it = list.getSelected();
        if (it == null || it.data == null) {
            return;
        }
        String url = (String) it.data;
        if ("UP".equals(url)) {
            if (curDir == null || curDir.length() < 10) {
                fillShortcuts();
                return;
            }
            int idx = curDir.lastIndexOf('/', curDir.length() - 2);
            if (idx <= 8) {
                fillShortcuts();
            } else {
                openDir(curDir.substring(0, idx + 1));
            }
            return;
        }
        if (url.endsWith("/")) {
            openDir(url);
            return;
        }
        byte[] data = FileUtil.read(url, MAX_BYTES);
        if (data == null) {
            ui.alert("读取失败:文件过大或没有存储权限\n(上限 900KB)");
            return;
        }
        String name = url.substring(url.lastIndexOf('/') + 1);
        ui.back();
        cb.onPicked(data, name);
    }

    private String pretty(String url) {
        String s = url;
        if (s.startsWith("file:///")) {
            s = s.substring(8);
        }
        if (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    public void paint(Graphics g) {
        paintTitle(g);
        list.paint(g);
        paintSoftbar(g, "上级目录", "取消");
    }

    public void onSoft1() {
        if (curDir == null) {
            fillShortcuts();
        } else {
            openSelected();
        }
    }

    public void pointerPressed(int px, int py) {
        if (py < UI.TITLE_H || py >= h - 24) {
            ui.back();
            return;
        }
        list.handlePointer(px, py);
    }

    public void pointerDragged(int px, int py) {
        list.drag(px, py);
    }

    public void pointerReleased(int px, int py) {
        list.release(px, py);
    }

    public void keyPressed(int keyCode) {
        super.keyPressed(keyCode);
    }
}
