// SPDX-License-Identifier: GPL-3.0-or-later
// JDK 25: java AlignLegacyGL.java <upstream lwjgl-glfw-classes.jar> <upstream lwjgl-opengl.jar> <output>
// Both inputs come from PojavLauncher b12ad048: see guest.lock.json.
import java.lang.classfile.*;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.*;

class AlignLegacyGL {
    static final String CAPS = "org/lwjgl/opengl/GLCapabilities.class";

    static Path pinned(String path, String sha) throws Exception {
        Path file = Path.of(path);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        if (!HexFormat.of().formatHex(hash).equals(sha)) throw new IllegalArgumentException(path);
        return file;
    }

    static byte[] align(byte[] input) {
        // Restore the Android initialization hook on the upstream class whose layout
        // matches the arm64 dispatch table (including EXT_framebuffer_blit_layers).
        ClassFile cf = ClassFile.of();
        int[] inserted = {0};
        CodeTransform hook = (code, element) -> {
            code.with(element);
            if (element instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD
                    && f.name().equalsString("forwardCompatible")) {
                code.aload(1).invokestatic(ClassDesc.of("org.lwjgl.opengl.PojavRendererInit"),
                    "onCreateCapabilities", MethodTypeDesc.of(ConstantDescs.CD_void,
                        ClassDesc.of("org.lwjgl.system.FunctionProvider")));
                inserted[0]++;
            }
        };
        byte[] result = cf.transformClass(cf.parse(input), ClassTransform.transformingMethodBodies(
            m -> m.methodName().equalsString("<init>"), hook));
        if (inserted[0] != 1) throw new IllegalStateException("Unexpected GLCapabilities constructor");
        return result;
    }

    public static void main(String[] args) throws Exception {
        Path original = pinned(args[0], "1bf89a90cbcc0bb4bd07511afc92e8345ff221d2a7ab1a04f2fcbc1bd09a3ffd");
        Path gl = pinned(args[1], "acc48e0eaa8eea0e9a4c16c371874c912afd3a5f83a9ea9bb28df91372e2c8c2");
        try (var src = new ZipFile(original.toFile()); var binding = new ZipFile(gl.toFile());
             var out = new ZipOutputStream(Files.newOutputStream(Path.of(args[2]), StandardOpenOption.CREATE_NEW))) {
            byte[] caps = align(binding.getInputStream(binding.getEntry(CAPS)).readAllBytes());
            if (src.getEntry(CAPS) == null) throw new IllegalArgumentException("Missing GLCapabilities");
            for (var e : java.util.Collections.list(src.entries())) {
                var entry = new ZipEntry(e.getName());
                entry.setTimeLocal(java.time.LocalDateTime.of(2000, 1, 1, 0, 0));
                out.putNextEntry(entry);
                if (CAPS.equals(e.getName())) out.write(caps);
                else try (var in = src.getInputStream(e)) { in.transferTo(out); }
                out.closeEntry();
            }
        }
    }
}
