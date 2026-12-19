package com.qq.client.ui.screens;

import java.util.Vector;

import javax.microedition.lcdui.Graphics;

import com.qq.client.Session;
import com.qq.client.model.Friend;
import com.qq.client.model.Group;
import com.qq.client.ui.ListView;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/** 转发目标选择页:复用内存里的好友/群列表,点一下即选定并返回聊天页。 */
public class ForwardPickerScreen extends Screen {

    public interface Listener {
        void onPick(String key);
    }

    private final Listener listener;
    private final ListView list = new ListView();

    public ForwardPickerScreen(Listener listener) {
        this.listener = listener;
        title = "转发到";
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
        list.setRowHeight(42);
        list.emptyText = "没有可选的好友或群";
        Vector f = session.friends;
        for (int i = 0; i < f.size(); i++) {
            Friend fr = (Friend) f.elementAt(i);
            if (fr.kind != Friend.KIND_PRIVATE) {
                continue;
            }
            String key = fr.key();
            list.addItem(UI.cut(session.displayName(key), 14),
                    "好友 " + fr.id, -1, 0, key);
        }
        Vector g = session.groups;
        for (int i = 0; i < g.size(); i++) {
            Group gr = (Group) g.elementAt(i);
            String key = gr.toFriend().key();
            list.addItem(UI.cut(session.displayName(key), 14),
                    "群 " + gr.groupId, -1, 0, key);
        }
        list.onSelect = new Runnable() {
            public void run() {
                ListView.Item it = list.getSelected();
                if (it == null) {
                    return;
                }
                if (listener != null) {
                    listener.onPick((String) it.data);
                }
                ui.back();
            }
        };
        add(list);
        setFocus(list);
    }

    public void paint(Graphics g) {
        UI.drawHeader(g, w, title, ui.canGoBack(), "选择");
        list.paint(g);
    }
}
