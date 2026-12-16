package javax.microedition.media;

/** JSR-135 桩:Controllable */
public interface Controllable {
    Control getControl(String controlType);

    Control[] getControls();
}
