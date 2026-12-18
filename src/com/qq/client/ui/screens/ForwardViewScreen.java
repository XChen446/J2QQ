package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;

import com.qq.client.ui.ListView;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 合并转发内容只读列表。 */
public class ForwardViewScreen extends Screen {

    private final Vector lines;
    private final ListView list = new ListView();

    public ForwardViewScreen(Vector lines) {
        this.lines = lines;
        title = "聊天记录";
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        list.x = 8;
        list.y = UI.TITLE_H + 4;
        list.width = w - 16;
        list.height = h - list.y - 4;
        list.setRowHeight(44);
        list.emptyText = "聊天记录为空";
        if (lines != null) {
            for (int i = 0; i < lines.size(); i++) {
                list.addItem(UI.cut((String) lines.elementAt(i), 30), null, -1, 0, null);
            }
        }
        add(list);
        setFocus(list);
    }

    public void paint(Graphics g) {
        UI.drawHeader(g, w, title, ui.canGoBack(), "只读");
        list.paint(g);
    }
}
