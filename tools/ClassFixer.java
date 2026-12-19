import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.attribute.MethodParametersAttribute;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * Make a jar that KEmulator nnmod can actually load.
 *
 * Two things it does, both forced by KEmulator (not by our code):
 *
 * 1) Drops the MethodParameters attribute.
 *    javac 25 emits it on the synthetic constructors of anonymous inner classes
 *    no matter which -g / -parameters flags are used. KEmulator's class loader
 *    runs the class through its own ASM MethodVisitor which does not implement
 *    visitParameter(), so the base implementation throws a bare RuntimeException
 *    and the class fails to link -- which surfaces much later as
 *    NoClassDefFoundError at the first use site.
 *
 * 2) Lowers the class-file major version to 48 (Java 1.4).
 *    KEmulator's CustomClassAdapter.visit() rejects anything >= 49 outright.
 *
 * Both are safe here: the bytecode we emit is plain Java-1.3 style (no lambdas,
 * no invokedynamic, no default methods), so nothing in it depends on the newer
 * class-file semantics.
 *
 * Usage: java ClassFixer <in.jar> <out.jar> [majorVersion]
 */
public final class ClassFixer {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: ClassFixer <in.jar> <out.jar> [major]");
            System.exit(2);
        }
        Path in = Path.of(args[0]);
        Path out = Path.of(args[1]);
        int major = args.length > 2 ? Integer.parseInt(args[2]) : 48;

        ClassFile cf = ClassFile.of();
        ClassTransform strip = ClassTransform.transformingMethods(
                MethodTransform.dropping(e -> e instanceof MethodParametersAttribute));

        int fixedCount = 0;
        int loweredCount = 0;
        int retargetCount = 0;
        try (JarFile jar = new JarFile(in.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(out))) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] data;
                try (var is = jar.getInputStream(entry)) {
                    data = is.readAllBytes();
                }
                if (entry.getName().endsWith(".class")) {
                    ClassModel cm = cf.parse(data);
                    byte[] fixed = cf.transformClass(cm, strip);
                    if (fixed.length != data.length) {
                        fixedCount++;
                    }
                    int beforeRetarget = fixed.length;
                    fixed = retargetStringBuilder(fixed);
                    if (fixed.length != beforeRetarget) {
                        retargetCount++;
                    }
                    int cur = ((fixed[6] & 0xFF) << 8) | (fixed[7] & 0xFF);
                    if (cur > major) {
                        fixed[6] = (byte) ((major >> 8) & 0xFF);
                        fixed[7] = (byte) (major & 0xFF);
                        loweredCount++;
                    }
                    data = fixed;
                }
                JarEntry ne = new JarEntry(entry.getName());
                jos.putNextEntry(ne);
                jos.write(data);
                jos.closeEntry();
            }
        }
        System.out.println("rebuilt " + out + ": " + fixedCount
                + " classes changed by attribute surgery, " + loweredCount
                + " lowered to v" + major + ", " + retargetCount
                + " classes retargeted StringBuilder->StringBuffer");
    }

    /**
     * javac 8+ emits java/lang/StringBuilder for runtime string concatenation.
     * CLDC 1.1 has no StringBuilder, but StringBuffer has every append/toString
     * overload javac uses. Rewrite the class name and descriptors in the
     * constant pool; bytecode offsets are untouched.
     */
    private static byte[] retargetStringBuilder(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        DataOutputStream dout = new DataOutputStream(out);
        int magic = in.readInt();
        int minor = in.readUnsignedShort();
        int major = in.readUnsignedShort();
        int count = in.readUnsignedShort();
        dout.writeInt(magic);
        dout.writeShort(minor);
        dout.writeShort(major);
        dout.writeShort(count);
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte();
            dout.writeByte(tag);
            switch (tag) {
                case 1: {
                    int len = in.readUnsignedShort();
                    byte[] utf = new byte[len];
                    in.readFully(utf);
                    String s = new String(utf, StandardCharsets.UTF_8);
                    if (s.indexOf("StringBuilder") >= 0) {
                        s = s.replace("StringBuilder", "StringBuffer");
                        utf = s.getBytes(StandardCharsets.UTF_8);
                    }
                    dout.writeShort(utf.length);
                    dout.write(utf);
                    break;
                }
                case 3:
                case 4:
                    copy(in, dout, 4);
                    break;
                case 5:
                case 6:
                    copy(in, dout, 8);
                    i++;
                    break;
                case 7:
                case 8:
                case 16:
                case 19:
                case 20:
                    copy(in, dout, 2);
                    break;
                case 9:
                case 10:
                case 11:
                case 12:
                case 17:
                case 18:
                    copy(in, dout, 4);
                    break;
                case 15:
                    copy(in, dout, 3);
                    break;
                default:
                    throw new IOException("unknown constant-pool tag " + tag);
            }
        }
        byte[] rest = new byte[in.available()];
        in.readFully(rest);
        dout.write(rest);
        dout.flush();
        return out.toByteArray();
    }

    private static void copy(DataInputStream in, DataOutputStream out, int n) throws IOException {
        byte[] b = new byte[n];
        in.readFully(b);
        out.write(b);
    }
}
