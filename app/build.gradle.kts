import java.security.MessageDigest
import java.util.zip.ZipFile

plugins { id("com.android.application") }
apply(plugin = "org.jetbrains.kotlin.plugin.compose")

/**
 * 微软正版登录的客户端 ID。**仓库不内置**：值来自工程根目录的 `.oauth_client_id.txt`
 * （已在 .gitignore 里）或环境变量 `OAUTH_CLIENT_ID`，两者都 trim —— 记事本 / echo 保存的文件
 * 常带结尾换行，而刷新令牌接口对多一个换行会返回 invalid_grant，表现成「登录凭据被服务器拒绝」。
 */
fun oauthClientId(): String {
    System.getenv("OAUTH_CLIENT_ID")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val file = rootProject.file(".oauth_client_id.txt")
    if (file.canRead() && file.isFile) {
        file.readText().trim().takeIf { it.isNotEmpty() }?.let { return it }
    }
    logger.warn("BUILD: 未配置 .oauth_client_id.txt / OAUTH_CLIENT_ID，正版登录将不可用（离线登录不受影响）。")
    return ""
}
val oauthClientIdValue: String = oauthClientId()

android {
    namespace = "dev.zpcl.nextlab"
    compileSdk {
        version = release(37)
    }
    buildFeatures { compose = true; prefab = true; buildConfig = true }
    ndkVersion = "27.3.13750724"
    externalNativeBuild { cmake { path = file("../native/CMakeLists.txt"); version = "3.22.1" } }
    packaging {
        jniLibs.useLegacyPackaging = true
        // 锁定的 Pojav 预编译件必须逐字节原样进包（AGP 默认会 strip，例如 libopenal.so 会被改写）。
        jniLibs.keepDebugSymbols += listOf("liblwjgl.so", "liblwjgl_opengl.so", "liblwjgl_stb.so", "liblwjgl_tinyfd.so",
            "liblwjgl_nanovg.so", "libfreetype.so", "libopenal.so", "libgl4es_114.so", "libjnidispatch.so", "libmobileglues.so",
            "libvirgl_test_server.so", "libOSMesa_*.so", "libglapi.so", "libglxshim.so", "libEGL_mesa.so",
            "libcutils.so", "libzink_dri.so").map { "**/$it" }
    }
    // Pojav b12ad048 的 arm64 LWJGL / gl4es / OpenAL 预编译件；清单与摘要见 native/guest/guest.lock.json。
    sourceSets["main"].jniLibs.srcDir("../native/guest/libs")
    // 随包渲染器：只收官方公开发布的二进制；来源、摘要与许可证见 native/renderers/renderers.lock.json。
    sourceSets["main"].jniLibs.srcDir("../native/renderers/libs")
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("generated/starlingJni").get().asFile)
    sourceSets["main"].assets.srcDir("../native/starling/assets")
    packaging.jniLibs.keepDebugSymbols += listOf("libstarling_*.so", "libsunrise_*.so", "libmod_*.so", "libjei.so", "libemutls.so").map { "**/$it" }
    androidResources { noCompress += listOf("zip", "xz") }
    defaultConfig {
        ndk { abiFilters += "arm64-v8a" }
        // 内置 Java 25（AngelAuraMC）的 libjli / libjvm 等全部 NEEDED libc++_shared.so，运行时包里不带；
        // 用 c++_shared 让 AGP 把 NDK 的 libc++_shared.so 打进 APK，否则 Java 25 一律「无法加载 libjli.so」。
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } }
        applicationId = "com.zpcl.next"
        minSdk = 26
        targetSdk = 36
        versionCode = 90
        versionName = "0.1.7-test"
        // 正版登录的客户端 ID 只来自本机文件/环境变量，源码与仓库里都没有它的明文。
        buildConfigField("String", "OAUTH_CLIENT_ID", "\"$oauthClientIdValue\"")
        testInstrumentationRunner = "dev.zpcl.nextlab.tests.EngineAcceptance"
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Keep the pinned Starling executables unmodified behind the ARM64 compatibility launchers.
val starlingNdk = androidComponents.sdkComponents.ndkDirectory
val starlingTools = listOf("java", "javac").map { tool ->
    tasks.register<Exec>("compileStarling" + tool.replaceFirstChar { it.uppercase() }) {
        val source = rootProject.file("native/starling/prepare_java.c")
        val output = layout.buildDirectory.file("starlingTools/libstarling_$tool.so").get().asFile
        val host = when {
            System.getProperty("os.name").startsWith("Windows") -> "windows-x86_64"
            System.getProperty("os.name").startsWith("Mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
        val clang = starlingNdk.get().file("toolchains/llvm/prebuilt/$host/bin/clang" +
            if (host.startsWith("windows")) ".exe" else "").asFile
        inputs.file(source)
        inputs.property("ndkClang", clang.absolutePath)
        outputs.file(output)
        doFirst { output.parentFile.mkdirs() }
        executable(clang)
        args("--target=aarch64-linux-android26", "-fPIE", "-pie", "-O2", "-Wall", "-Werror",
            "-Wl,-z,max-page-size=16384", "-Wl,-z,relro,-z,now")
        if (tool == "javac") args("-DJAVAC")
        args(source.absolutePath, "-o", output.absolutePath)
    }
}
val stageStarlingJni by tasks.registering(Sync::class) {
    from(rootProject.file("native/starling/lib")) {
        rename { if (it == "libstarling_java.so" || it == "libstarling_javac.so")
            it.replace("libstarling_", "libstarling_original_") else it }
    }
    from(starlingTools) { into("arm64-v8a") }
    into(layout.buildDirectory.dir("generated/starlingJni"))
}
tasks.named("preBuild") { dependsOn(stageStarlingJni) }

// A source-only checkout must not silently produce an APK with no guest runtime.
// 四套内置 Java 的索引摘要与 RuntimeProvision.BundledJava 中编译进 APK 的信任根一致。
val bundledJava = mapOf(
    8 to "318825cd1b9095c5382acfca0e4cecd09e3a5cd17149323c54d50b8987d01fa8",
    17 to "ab455cd282c14630b1fed0d561e7f0228f97e0cdbf32a2b7d3b921c9455eb8d3",
    21 to "8048100ad4976e3f43d1439d6156758c0213f974fd859a630990e0a2dbe660a3",
    25 to "45bfc035d5ce4520d01e4ff7a23260be34e24033acac42ba79fbd3fc5627f4da",
)
val verifyGuestRuntime by tasks.registering {
    val assets = layout.projectDirectory.dir("src/main/assets/runtime")
    val files = bundledJava.keys.flatMap { listOf(assets.file("jre$it-arm64.zip").asFile, assets.file("jre$it-arm64.index").asFile) }
    inputs.files(files)
    val marker = layout.buildDirectory.file("verified/runtime.index.sha256")
    outputs.file(marker)
    doLast {
        fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
        for ((major, pinned) in bundledJava) {
            val zip = assets.file("jre$major-arm64.zip").asFile
            val index = assets.file("jre$major-arm64.index").asFile
            check(hex(MessageDigest.getInstance("SHA-256").digest(index.readBytes())) == pinned) { "Unexpected JRE $major index" }
            check(zip.length() in 1..(96L * 1024 * 1024)) { "Prepare JRE $major with native/runtime/prepare_bundled.py" }
            val members = index.readLines(Charsets.US_ASCII).filter { it.isNotEmpty() }.associate { line ->
                val (digest, length, path) = line.split('\t'); path to (length.toLong() to digest)
            }
            ZipFile(zip).use { archive ->
                check(archive.size() == members.size) { "JRE $major member count" }
                for ((path, spec) in members) {
                    val entry = checkNotNull(archive.getEntry(path)) { "JRE $major member missing: $path" }
                    check(entry.size == spec.first)
                    val md = MessageDigest.getInstance("SHA-256")
                    archive.getInputStream(entry).use { input ->
                        val buf = ByteArray(65536); var total = 0L
                        while (true) { val n = input.read(buf); if (n < 0) break; total += n; check(total <= spec.first); md.update(buf, 0, n) }
                        check(total == spec.first)
                    }
                    check(hex(md.digest()) == spec.second) { "JRE $major member checksum failed: $path" }
                }
            }
        }
        marker.get().asFile.apply { parentFile.mkdirs(); writeText(bundledJava.values.joinToString("\n")) }
    }
}
// LWJGL 胶水 JAR 与客体原生库必须与 guest.lock.json 逐字节一致，缺一个就不出包。
val verifyBundledJna by tasks.registering {
    val lock = rootProject.file("native/jna/jna-5.19.1.lock.json")
    val aar = rootProject.file("native/jna/jna-5.19.1.aar")
    val native = layout.projectDirectory.file("src/main/assets/jna/5.19.1-mojang/arm64-v8a/libjnidispatch.so").asFile
    val host = if (System.getProperty("os.name").startsWith("Windows")) "windows-x86_64" else "linux-x86_64"
    val exe = if (System.getProperty("os.name").startsWith("Windows")) ".exe" else ""
    val sdkPath = System.getenv("ANDROID_HOME") ?: "D:/android-sdk"
    val tools = file("$sdkPath/ndk/${android.ndkVersion}/toolchains/llvm/prebuilt/$host/bin")
    val readelf = tools.resolve("llvm-readelf$exe")
    inputs.files(lock, aar, native)
    doLast {
        fun sha(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        @Suppress("UNCHECKED_CAST")
        val data = groovy.json.JsonSlurper().parse(lock) as Map<String, Any>
        check(sha(aar) == data["sourceSha256"]) { "JNA Android AAR source digest mismatch" }
        check(native.length() == (data["nativeSize"] as Number).toLong() && sha(native) == data["nativeSha256"]) { "JNA native asset digest mismatch" }
        ZipFile(aar).use { zip ->
            val entry = checkNotNull(zip.getEntry(data["nativePath"].toString())) { "JNA AAR missing Android arm64 native" }
            check(entry.size == native.length()) { "JNA AAR native size mismatch" }
            val aarSha = MessageDigest.getInstance("SHA-256").digest(zip.getInputStream(entry).use { it.readBytes() }).joinToString("") { "%02x".format(it) }
            check(aarSha == data["nativeSha256"]) { "JNA asset does not match official AAR" }
        }
        val headers = providers.exec { commandLine(readelf, "-h", native); isIgnoreExitValue = true }.standardOutput.asText.get()
        check("AArch64" in headers) { "JNA native is not AArch64" }
        val segments = providers.exec { commandLine(readelf, "-l", native); isIgnoreExitValue = true }.standardOutput.asText.get()
        check(segments.lineSequence().filter { " LOAD " in it }.all { it.trimEnd().endsWith("0x4000") }) { "JNA native is not 16 KiB aligned" }
    }
}
val verifyLwjglShaderc by tasks.registering {
    val library = layout.projectDirectory.file("src/main/assets/lwjgl34/libshaderc.so").asFile
    val script = rootProject.file("native/lwjgl34/verify_shaderc_symbols.py")
    val symbols = rootProject.file("native/lwjgl34/lwjgl341-spv-symbols.txt")
    val host = if (System.getProperty("os.name").startsWith("Windows")) "windows-x86_64" else "linux-x86_64"
    val exe = if (System.getProperty("os.name").startsWith("Windows")) ".exe" else ""
    val sdkPath = System.getenv("ANDROID_HOME") ?: "D:/android-sdk"
    val ndkPath = file("$sdkPath/ndk/${android.ndkVersion}")
    val tools = ndkPath.resolve("toolchains/llvm/prebuilt/$host/bin")
    val readelf = tools.resolve("llvm-readelf$exe")
    val nm = tools.resolve("llvm-nm$exe")
    inputs.files(library, script, symbols)
    doLast {
        val python = System.getenv("PYTHON") ?: "python"
        val result = providers.exec {
            commandLine(python, script.absolutePath, "--library", library.absolutePath,
                "--readelf", readelf.absolutePath, "--nm", nm.absolutePath, "--symbols", symbols.absolutePath)
            isIgnoreExitValue = true
        }.result.get()
        check(result.exitValue == 0) { "LWJGL shaderc SPV export / ELF alignment verification failed" }
    }
}
val verifyGuestLibraries by tasks.registering {
    val lock = rootProject.file("native/guest/guest.lock.json")
    val libs = rootProject.file("native/guest/libs/arm64-v8a")
    val jar = layout.projectDirectory.file("src/main/assets/lwjgl3/lwjgl-glfw-classes.jar").asFile
    inputs.file(lock); inputs.dir(libs); inputs.file(jar)
    val marker = layout.buildDirectory.file("verified/guest.libs.sha256")
    outputs.file(marker)
    doLast {
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        @Suppress("UNCHECKED_CAST")
        val pojav = (groovy.json.JsonSlurper().parse(lock) as Map<String, Any>)["pojav"] as Map<String, Any>
        val table = pojav["nativeTable"] as Map<String, List<Any>>
        val present = libs.listFiles().orEmpty().filter { it.isFile }.map { it.name }.toSet()
        check(present == table.keys) { "native/guest/libs/arm64-v8a 与锁定清单不一致：$present" }
        for ((name, row) in table) {
            val f = File(libs, name)
            check(f.length() == (row[2] as Number).toLong() && sha(f) == row[1]) { "客体原生库校验失败：$name" }
        }
        val jarSpec = pojav["alignedJar"] as Map<String, Any>
        check(jar.length() == (jarSpec["size"] as Number).toLong() && sha(jar) == jarSpec["sha256"]) { "lwjgl-glfw-classes.jar 校验失败" }
        marker.get().asFile.apply { parentFile.mkdirs(); writeText(table.values.joinToString("\n") { it[1].toString() }) }
    }
}
// 随包渲染器与 renderers.lock.json 逐字节一致。
val verifyRenderers by tasks.registering {
    val lock = rootProject.file("native/renderers/renderers.lock.json")
    val libs = rootProject.file("native/renderers/libs/arm64-v8a")
    inputs.file(lock); inputs.dir(libs)
    val marker = layout.buildDirectory.file("verified/renderers.sha256")
    outputs.file(marker)
    doLast {
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        @Suppress("UNCHECKED_CAST")
        val table = (groovy.json.JsonSlurper().parse(lock) as Map<String, Any>)["renderers"] as Map<String, Map<String, Any>>
        val present = libs.listFiles().orEmpty().filter { it.isFile }.map { it.name }.toSet()
        check(present == table.keys) { "native/renderers/libs/arm64-v8a 与锁定清单不一致：$present" }
        for ((name, row) in table) {
            val f = File(libs, name)
            check(f.length() == (row["size"] as Number).toLong() && sha(f) == row["sha256"]) { "渲染器校验失败：$name" }
            check(rootProject.file(row["licenseFile"].toString()).isFile) { "渲染器缺少许可证：$name" }
        }
        marker.get().asFile.apply { parentFile.mkdirs(); writeText(table.values.joinToString("\n") { it["sha256"].toString() }) }
    }
}
tasks.named("preBuild") { dependsOn(verifyGuestRuntime, verifyGuestLibraries, verifyRenderers, verifyLwjglShaderc, verifyBundledJna) }

// Package an actual Java SE class-file JAR for the guest VM, not an Android/Dex class.
val compileGuestProbe by tasks.registering(JavaCompile::class) {
    source(fileTree("src/engineProbe/java") { include("**/*.java") })
    classpath = files()
    destinationDirectory.set(layout.buildDirectory.dir("engineProbe/classes"))
    options.release.set(8)
    options.encoding = "UTF-8"
}
val packGuestProbe by tasks.registering(Jar::class) {
    from(compileGuestProbe.flatMap { it.destinationDirectory })
    archiveFileName.set("next-probe.jar")
    destinationDirectory.set(layout.buildDirectory.dir("generated/nextGuestJar"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
abstract class StageGuestAssets : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val guestJar: RegularFileProperty
    @get:OutputDirectory abstract val assetsRoot: DirectoryProperty
    @TaskAction fun stage() {
        val dest = assetsRoot.file("engine/next-probe.jar").get().asFile
        dest.parentFile.mkdirs()
        guestJar.get().asFile.copyTo(dest, overwrite = true)
    }
}
androidComponents.onVariants { variant ->
    val stage = tasks.register<StageGuestAssets>("stage${variant.name.replaceFirstChar { it.uppercase() }}GuestAssets") {
        guestJar.set(packGuestProbe.flatMap { it.archiveFile })
    }
    variant.sources.assets?.addGeneratedSourceDirectory(stage, StageGuestAssets::assetsRoot)
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation-android:1.12.1")
    implementation("androidx.compose.animation:animation-android:1.12.1")
    implementation("androidx.compose.material3:material3:1.5.0-beta02")
    implementation("org.tukaani:xz:1.10")
    implementation("org.bouncycastle:bcprov-jdk18on:1.81")
    // 只用来钩住游戏 JVM 的 exit()（思路同 FCL / ZL），MIT；1.1.x 起为 16 KB 页对齐。
    implementation("com.bytedance:bytehook:1.1.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0") {
        // The static-analysis annotation jar is not needed at runtime.
        exclude(group = "com.google.errorprone", module = "error_prone_annotations")
    }
    testImplementation("junit:junit:4.13.2")
    // 用 Robolectric 在 JVM 上真正组合界面，复现界面崩溃（不进 APK）。
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4-android:1.12.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.12.1")
}
