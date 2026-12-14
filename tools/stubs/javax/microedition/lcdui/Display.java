package javax.microedition.lcdui;

import javax.microedition.midlet.MIDlet;

/** MIDP 桩 */
public class Display {
    public static Display getDisplay(MIDlet m) {
        return new Display();
    }

    public void setCurrent(Displayable d) {
    }

    public void callSerially(Runnable r) {
        r.run();
    }
}
