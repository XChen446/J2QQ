package javax.microedition.rms;

/** MIDP 桩:无实际存储,只保证编译 */
public class RecordStore {

    public static RecordStore openRecordStore(String name, boolean createIfNecessary) throws Exception {
        return new RecordStore();
    }

    public static void deleteRecordStore(String name) throws Exception {
    }

    public int getNumRecords() throws Exception {
        return 0;
    }

    public byte[] getRecord(int recordId) throws Exception {
        return new byte[0];
    }

    public void setRecord(int recordId, byte[] newRecordData, int offset, int numBytes) throws Exception {
    }

    public int addRecord(byte[] data, int offset, int numBytes) throws Exception {
        return 1;
    }

    public void closeRecordStore() throws Exception {
    }
}
