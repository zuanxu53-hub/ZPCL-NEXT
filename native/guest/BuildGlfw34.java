// SPDX-License-Identifier: GPL-3.0-or-later
// JDK 25: compile alongside AlignLegacyGL.java. Arguments: APK assets, LWJGL 3.4.3
// jars directory, 26.1 jars directory, LWJGL LICENSE.md. No desktop natives.
import java.lang.classfile.*;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

class BuildGlfw34 {
    static byte[] bridge(byte[] original) {
        var cf = ClassFile.of();
        // The Android GLFW bridge uses the former int-sized copy overload.
        return cf.transformClass(cf.parse(original), ClassTransform.transformingMethodBodies((code, el) -> {
            if (el instanceof InvokeInstruction i && i.owner().asInternalName().equals("org/lwjgl/system/MemoryUtil")
                    && i.name().equalsString("memCopy") && i.type().equalsString("(JJI)V")) {
                code.i2l().invokestatic(i.owner().asSymbol(), "memCopy", MethodTypeDesc.ofDescriptor("(JJJ)V"));
            } else code.with(el);
        }));
    }
    public static void main(String[] args) throws Exception {
        var assets = Path.of(args[0]);
        var modules = Path.of(args[1]);
        var mc = Path.of(args[2]);
        var entries = new TreeMap<String,byte[]>();
        var legacy = assets.resolve("lwjgl3/lwjgl-glfw-classes.jar");
        var overlay = assets.resolve("lwjgl34/lwjgl-library-overlay.jar");
        var android = Set.of("GLFW","CallbackBridge","GLFWWindowProperties","GLFW$Functions",
                "EventLoop","AndroidIme","GLFWIMEStatusCallback","GLFWIMEStatusCallbackI",
                "GLFWPreeditCallback","GLFWPreeditCallbackI");
        for (var file : List.of(modules.resolve("lwjgl-3.4.3.jar"), modules.resolve("lwjgl-opengl-3.4.3.jar"),
                modules.resolve("lwjgl-openal-3.4.3.jar"), modules.resolve("lwjgl-stb-3.4.3.jar"),
                modules.resolve("lwjgl-freetype-3.4.3-mojang-2.15.0.jar"),
                mc.resolve("lwjgl-tinyfd-3.4.1.jar"), mc.resolve("lwjgl-glfw-3.4.1.jar"), overlay, legacy)) {
            try (var zip = new ZipFile(file.toFile())) {
                for (var e : Collections.list(zip.entries())) {
                    String n = e.getName();
                    if (!n.endsWith(".class") || n.endsWith("module-info.class")) continue;
                    // The Android IME adapters are final and delegate directly, without desktop containers.
                    if (n.startsWith("org/lwjgl/glfw/GLFWIMEStatusCallback$") ||
                            n.startsWith("org/lwjgl/glfw/GLFWPreeditCallback$")) continue;
                    if (file.equals(legacy) && !n.startsWith("android/util/") &&
                            !n.equals("org/lwjgl/opengl/PojavRendererInit.class") &&
                            !(n.startsWith("org/lwjgl/glfw/") && android.contains(n.substring("org/lwjgl/glfw/".length(),n.length()-6)))) continue;
                    byte[] b = zip.getInputStream(e).readAllBytes();
                    if (n.equals(AlignLegacyGL.CAPS)) b = AlignLegacyGL.align(b);
                    if (n.equals("org/lwjgl/glfw/GLFW.class") && file.equals(legacy)) b = bridge(b);
                    entries.put(n,b);
                }
            }
        }
        entries.put("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nMulti-Release: true\r\nAutomatic-Module-Name: org.lwjgl\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        entries.put("META-INF/LICENSE-LWJGL.md",Files.readAllBytes(Path.of(args[3])));
        try (var out = new ZipOutputStream(Files.newOutputStream(assets.resolve("lwjgl34/lwjgl-glfw34.jar")))) {
            for (var entry : entries.entrySet()) {
                var e = new ZipEntry(entry.getKey());
                e.setTimeLocal(java.time.LocalDateTime.of(2000,1,1,0,0));
                out.putNextEntry(e);
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        // Fail the build on stale desktop subclasses or an incompatible MemoryUtil.
        var path = assets.resolve("lwjgl34/lwjgl-glfw34.jar");
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{path.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            for (String name : entries.keySet()) {
                if (name.startsWith("org/lwjgl/") && name.endsWith(".class"))
                    Class.forName(name.substring(0, name.length()-6).replace('/', '.'), false, loader);
            }
            var memory = loader.loadClass("org.lwjgl.system.MemoryUtil");
            memory.getMethod("memFree", java.nio.ByteBuffer.class);
            memory.getMethod("memFree", java.nio.IntBuffer.class);
        }
    }
}
