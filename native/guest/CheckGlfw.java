// SPDX-License-Identifier: GPL-3.0-or-later
// JDK 25: java CheckGlfw.java <Android LWJGL jar> <Minecraft client jar>
import java.lang.classfile.*;
import java.lang.classfile.constantpool.*;
import java.util.*;
import java.util.zip.*;

class CheckGlfw {
    public static void main(String[] args) throws Exception {
        var cf = ClassFile.of();
        var methods = new TreeSet<String>();
        var calls = new TreeSet<String>();
        try (var lib = new ZipFile(args[0]); var client = new ZipFile(args[1])) {
            var owner = "org/lwjgl/glfw/GLFW";
            for (var m : cf.parse(lib.getInputStream(lib.getEntry(owner+".class")).readAllBytes()).methods())
                methods.add(m.methodName().stringValue()+m.methodType().stringValue());
            for (var e : Collections.list(client.entries())) {
                if (!e.getName().endsWith(".class")) continue;
                byte[] data;
                try (var in = client.getInputStream(e)) { data = in.readAllBytes(); }
                for (var ref : cf.parse(data).constantPool())
                    if (ref instanceof MethodRefEntry m && m.owner().asInternalName().equals(owner))
                        calls.add(m.name().stringValue()+m.type().stringValue());
            }
        }
        System.out.println("Referenced GLFW methods: "+calls.size());
        calls.removeAll(methods);
        if (!calls.isEmpty()) throw new IllegalStateException("Missing: "+calls);
    }
}
