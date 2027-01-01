// SPDX-License-Identifier: GPL-3.0-or-later
// After AlignLegacyGL: javac --release 8 -cp aligned.jar -d classes glfw/*.java
// JDK 25: java ExtendGlfw.java aligned.jar classes output.jar
import java.lang.classfile.*;
import java.lang.constant.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static java.lang.constant.ConstantDescs.*;

class ExtendGlfw {
    static final ClassDesc IME = ClassDesc.of("org.lwjgl.glfw.AndroidIme");
    static final String DIR = "org/lwjgl/glfw/";
    static byte[] extend(byte[] original, byte[] helper) {
        var cf = ClassFile.of();
        ClassTransform add = ClassTransform.endHandler(b -> {
            for (var m : cf.parse(helper).methods()) {
                String name = m.methodName().stringValue();
                if (!name.startsWith("glfw")) continue;
                var desc = m.methodTypeSymbol();
                b.withMethodBody(name, desc, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> {
                    int slot = 0;
                    for (var param : desc.parameterList()) {
                        var k = TypeKind.from(param);
                        code.loadLocal(k, slot);
                        slot += k.slotSize();
                    }
                    code.invokestatic(IME, name, desc).return_(TypeKind.from(desc.returnType()));
                });
            }
        });
        ClassTransform patch = (builder, element) -> {
            if (element instanceof MethodModel m) {
                String name = m.methodName().stringValue();
                if (Set.of("glfwGetInputMode","glfwSetInputMode","glfwDestroyWindow").contains(name)) {
                    builder.transformMethod(m, MethodTransform.transformingCode(new CodeTransform() {
                        public void atStart(CodeBuilder code) {
                            if (name.equals("glfwDestroyWindow")) {
                                code.lload(0).invokestatic(IME, "destroy", MethodTypeDesc.of(CD_void, CD_long));
                                return;
                            }
                            var original = code.newLabel();
                            code.iload(2).ldc(208903).if_icmpne(original).lload(0);
                            if (name.equals("glfwGetInputMode"))
                                code.invokestatic(IME, "get", MethodTypeDesc.of(CD_int, CD_long)).ireturn();
                            else code.iload(3).invokestatic(IME, "set", MethodTypeDesc.of(CD_void, CD_long, CD_int)).return_();
                            code.labelBinding(original);
                        }
                        public void accept(CodeBuilder cb, CodeElement el) { cb.with(el); }
                    }));
                    return;
                }
            }
            builder.with(element);
        };
        return cf.transformClass(cf.parse(original), patch.andThen(add));
    }
    static void write(ZipOutputStream out, String path, byte[] bytes) throws Exception {
        var entry = new ZipEntry(path);
        entry.setTimeLocal(java.time.LocalDateTime.of(2000,1,1,0,0));
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }
    public static void main(String[] args) throws Exception {
        var classes = Path.of(args[1]).resolve(DIR);
        try (var jar = new ZipFile(args[0]); var out = new ZipOutputStream(Files.newOutputStream(Path.of(args[2])))) {
            for (var e : Collections.list(jar.entries())) {
                var bytes = jar.getInputStream(e).readAllBytes();
                if (e.getName().equals(DIR+"GLFW.class"))
                    bytes = extend(bytes, Files.readAllBytes(classes.resolve("AndroidIme.class")));
                write(out,e.getName(),bytes);
            }
            for (String c : List.of("AndroidIme", "GLFWIMEStatusCallback", "GLFWIMEStatusCallbackI",
                    "GLFWPreeditCallback", "GLFWPreeditCallbackI"))
                write(out,DIR+c+".class",Files.readAllBytes(classes.resolve(c+".class")));
        }
    }
}
