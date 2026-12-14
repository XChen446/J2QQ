import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Graphics;
import javax.microedition.midlet.MIDlet;

/**
 * 最小诊断 MIDlet:纯 Canvas + 一行文字,无任何 J2QQ 依赖。
 * 用于在真机上二分定位启动失败原因:工具链/清单 vs 应用代码。
 */
public class HelloMIDlet extends MIDlet {

    public void startApp() {
        Display.getDisplay(this).setCurrent(new HelloCanvas());
    }

    public void pauseApp() {
    }

    public void destroyApp(boolean unconditional) {
        notifyDestroyed();
    }
}

class HelloCanvas extends Canvas {

    protected void paint(Graphics g) {
        g.setColor(0xFFFFFF);
        g.fillRect(0, 0, getWidth(), getHeight());
        g.setColor(0x000000);
        g.drawString("Hello J2QQ", getWidth() / 2, getHeight() / 2,
                Graphics.TOP | Graphics.HCENTER);
    }
}
