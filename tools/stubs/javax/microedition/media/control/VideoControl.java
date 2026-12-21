package javax.microedition.media.control;

import javax.microedition.media.Control;
import javax.microedition.media.MediaException;

/** JSR-135 桩:VideoControl(只列原生 GIF 播放用到的签名)。 */
public interface VideoControl extends Control {
    int USE_GUI_PRIMITIVE = 0;
    int USE_DIRECT_VIDEO = 1;

    Object initDisplayMode(int mode, Object display) throws MediaException;

    int getSourceWidth();

    int getSourceHeight();

    void setDisplayLocation(int x, int y);

    void setDisplaySize(int width, int height) throws MediaException;

    void setVisible(boolean visible) throws MediaException;

    void setDisplayFullScreen(boolean fullScreen) throws MediaException;

    byte[] getSnapshot(String imageType) throws MediaException;
}
