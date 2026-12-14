package javax.microedition.io;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** MIDP 桩 */
public interface StreamConnection extends Connection {
    InputStream openInputStream() throws IOException;

    OutputStream openOutputStream() throws IOException;
}
