package javax.microedition.io.file;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;

import javax.microedition.io.Connection;

/** JSR-75 桩:FileConnection(仅编译校验) */
public interface FileConnection extends Connection {

    boolean isDirectory() throws IOException;

    boolean exists() throws IOException;

    boolean canRead() throws IOException;

    boolean canWrite() throws IOException;

    void create() throws IOException;

    void delete() throws IOException;

    void mkdir() throws IOException;

    void rename(String newName) throws IOException;

    long fileSize() throws IOException;

    String getName();

    String getPath();

    String getURL();

    Enumeration list(String filter, boolean includeHidden) throws IOException;

    InputStream openInputStream() throws IOException;

    OutputStream openOutputStream() throws IOException;

    DataInputStream openDataInputStream() throws IOException;

    DataOutputStream openDataOutputStream() throws IOException;

    void setFileConnection(String fileName) throws IOException;
}
