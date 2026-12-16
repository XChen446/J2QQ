package javax.microedition.media.control;

import java.io.InputStream;
import java.io.OutputStream;

import javax.microedition.media.Control;
import javax.microedition.media.MediaException;

/** JSR-135 桩:RecordControl */
public interface RecordControl extends Control {
    void commit() throws MediaException;

    String getContentType();

    void reset();

    void setRecordLocation(String locator) throws MediaException;

    int setRecordSizeLimit(int size) throws MediaException;

    void setRecordStream(OutputStream stream);

    void startRecord();

    void stopRecord();
}
