package dev.zpcl.probe;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 在一次性 JVM 中运行安装器的一个处理步骤：args[0] 为结果文件，args[1] 为主类，其余原样传入。
 * 主类与类路径均由启动器根据安装器清单组装；本类只负责调用并写回执。
 */
public final class Processor {
    private Processor() {}

    private static void receipt(File file, String text) throws Exception {
        File part = new File(file.getPath() + ".part");
        try (FileOutputStream raw = new FileOutputStream(part); Writer w = new OutputStreamWriter(raw, StandardCharsets.UTF_8)) {
            w.write(text);
            w.flush();
            raw.getFD().sync();
        }
        if (!part.renameTo(file)) throw new IllegalStateException("cannot write receipt");
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || !args[1].matches("[A-Za-z_$][A-Za-z0-9_$.]{0,255}")) {
            throw new IllegalArgumentException("invalid processor input");
        }
        File result = new File(args[0]);
        try {
            Method main = Class.forName(args[1], true, ClassLoader.getSystemClassLoader()).getMethod("main", String[].class);
            if (!Modifier.isStatic(main.getModifiers())) throw new IllegalStateException("main is not static");
            main.invoke(null, (Object) Arrays.copyOfRange(args, 2, args.length));
            receipt(result, "ok\n");
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            cause.printStackTrace();
            receipt(result, "fail\n" + String.valueOf(cause).replace('\n', ' '));
            System.exit(1);
        } catch (Throwable e) {
            e.printStackTrace();
            receipt(result, "fail\n" + String.valueOf(e).replace('\n', ' '));
            System.exit(1);
        }
    }
}
