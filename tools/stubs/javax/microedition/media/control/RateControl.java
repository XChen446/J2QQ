package javax.microedition.media.control;

import javax.microedition.media.Control;
import javax.microedition.media.MediaException;

/** JSR-135 桩:可选 RateControl(倍速);设备不支持时 getControl 返回 null。 */
public interface RateControl extends Control {
    int setRate(int milliFactor) throws MediaException;

    int getRate();

    int getMinRate();

    int getMaxRate();
}
