package dev.zpcl.probe;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/** A Java SE main, compiled as a separate class-file JAR: never compiled into ART/Dex. */
public final class Check {
    private Check() {}
    private static String field(String key) {
        String v = System.getProperty(key, "unknown");
        return v.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !args[1].matches("[0-9a-f]{32}")) throw new IllegalArgumentException("invalid probe input");
        if (!java.nio.file.Files.isSameFile(new File(".").toPath(), new File(args[0]).toPath())) {
            throw new IllegalStateException("JVM did not start in its private run directory");
        }
        File out = new File("java-result");
        File part = new File("java-result.part");
        try (FileOutputStream raw = new FileOutputStream(part); Writer w = new OutputStreamWriter(raw, StandardCharsets.UTF_8)) {
            w.write(args[1] + "\n" + field("java.version") + "\n" + field("java.vm.name") + "\n" + field("os.arch") + "\n");
            w.flush(); raw.getFD().sync();
        }
        if (!part.renameTo(out)) throw new IllegalStateException("Could not deliver JVM evidence");
        System.out.println("Next engine: Java SE main completed");
    }
}
