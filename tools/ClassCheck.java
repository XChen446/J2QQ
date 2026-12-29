import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Build-time assertion: every class in the jar must be loadable by KEmulator
 * and by a real handset.
 *
 *   - major version <= 48   (KEmulator's CustomClassAdapter rejects >= 49)
 *   - no MethodParameters   (javac 25 emits it on anonymous classes, and
 *                            KEmulator's MethodVisitor does not implement
 *                            visitParameter -- it throws a bare RuntimeException
 *                            that later shows up as NoClassDefFoundError)
 *
 * Having this in the build means a bad jar fails loudly instead of dying
 * somewhere deep in the UI with an unrelated-looking error.
 */
public final class ClassCheck {

    private static final String[] FORBIDDEN_REFS = {
            "java/lang/StringBuilder",
            "java/lang/CharSequence",
            "java/lang/Appendable",
            "java/lang/Iterable",
            "java/util/HashMap",
            "java/util/concurrent/",
            "java/math/"
    };

    public static void main(String[] args) throws Exception {
        Path jarPath = Path.of(args[0]);
        int maxMajor = args.length > 1 ? Integer.parseInt(args[1]) : 48;
        ClassFile cf = ClassFile.of();
        int n = 0;
        int bad = 0;
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                if (!e.getName().endsWith(".class")) {
                    continue;
                }
                n++;
                byte[] data;
                try (var is = jar.getInputStream(e)) {
                    data = is.readAllBytes();
                }
                ClassModel cm = cf.parse(data);
                if (cm.majorVersion() > maxMajor) {
                    System.out.println("  BAD  " + e.getName()
                            + "  major=" + cm.majorVersion());
                    bad++;
                    continue;
                }
                String refs = new String(data, StandardCharsets.ISO_8859_1);
                String forbidden = null;
                for (int i = 0; i < FORBIDDEN_REFS.length; i++) {
                    if (refs.indexOf(FORBIDDEN_REFS[i]) >= 0) {
                        forbidden = FORBIDDEN_REFS[i];
                        break;
                    }
                }
                if (forbidden != null) {
                    System.out.println("  BAD  " + e.getName()
                            + "  references " + forbidden);
                    bad++;
                    continue;
                }
                // Check the method owner too. Desktop tests may call this API, MIDlets cannot.
                for (var entry : cm.constantPool()) {
                    if (entry instanceof MethodRefEntry method
                            && method.owner().asInternalName().equals("java/util/Random")
                            && method.name().equalsString("nextBytes")) {
                        System.out.println("  BAD  " + e.getName() + "  calls Random.nextBytes");
                        bad++;
                        break;
                    }
                }
                boolean hasParams = cm.methods().stream()
                        .flatMap(m -> m.attributes().stream())
                        .anyMatch(a -> "MethodParameters".equals(a.attributeName().stringValue()));
                if (hasParams) {
                    System.out.println("  BAD  " + e.getName() + "  has MethodParameters");
                    bad++;
                }
            }
        }
        if (bad > 0) {
            System.out.println("  " + bad + " of " + n + " classes are not device-compatible");
            System.exit(1);
        }
        System.out.println("      OK: " + n + " classes, all <= v" + maxMajor
                + ", no MethodParameters, no CLDC-forbidden refs");
    }
}
