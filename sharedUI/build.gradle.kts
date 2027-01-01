import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlinx.serialization)
}

val olcboxVersion = providers.gradleProperty("olcbox.version").orElse("1.0.0")
val olcboxVersionValue = olcboxVersion.get()

// Which build a user is looking at. The version cannot say: the patch number is
// the CI run number, so a nightly and a local Xcode archive both call themselves
// 1.0.273. The short SHA tells them apart, and the `*` says the tree had
// uncommitted edits — the most useful thing this line can tell whoever is editing.
//
// Eager, like olcboxVersionValue above: this is a build input, not a lazy output.
// runCatching because a source tree with no git, or no git binary, is a build that
// should still succeed and simply not know its SHA.
fun gitOutput(vararg args: String): String? = runCatching {
    val output = providers.exec {
        workingDir = rootProject.layout.projectDirectory.asFile
        commandLine(listOf("git") + args)
        isIgnoreExitValue = true
    }
    if (output.result.get().exitValue != 0) {
        null
    } else {
        output.standardOutput.asText.get().trim().ifBlank { null }
    }
}.getOrNull()

val olcboxBuildIdValue: String = providers.gradleProperty("olcbox.buildId").orNull
    ?: gitOutput("rev-parse", "--short=7", "HEAD")?.let { sha ->
        if (gitOutput("status", "--porcelain").isNullOrBlank()) sha else "$sha*"
    }
    ?: "local"
// Machine-local build inputs, read from local.properties.
//
// Deliberately NOT a gradle property: this repository is public and its own
// gradle.properties is tracked, so the file a person is most likely to reach for
// is the one that would publish the value. local.properties is gitignored.
//
// It exists because the environment variable is not a local route at all —
// Xcode's build phases do not inherit the shell's environment, so exporting one
// in a terminal never reaches the gradle that Xcode runs.
//
// Read plainly, the way this file reads its environment variables. A `fileContents`
// provider was tried first and silently yielded nothing — the task ran, the key
// stayed empty — and a build input that can fail without saying so is worth less
// than the laziness it buys.
val localBuildProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun localBuildProperty(name: String): String? =
    localBuildProperties.getProperty(name)?.takeIf { it.isNotBlank() }

// The same value in gradle.properties would be committed and published. Say so
// loudly rather than let it happen quietly. Only the tracked file is checked,
// so this cannot misfire on a location that would have been safe.
require(!rootProject.file("gradle.properties").readText().contains("olcbox.cryptKey")) {
    "olcbox.cryptKeyV1 and V2 belong in local.properties (gitignored), not gradle.properties " +
        "(tracked, and this repository is public)."
}

// crypt1 client key + admin unlock hash: baked at build time (absent ⇒ features
// off, so a crypt1 link imports as "No valid ProofKit config found").
val olcboxCryptKeyV1 = providers.environmentVariable("OLCBOX_CRYPT_KEY_V1")
    .orElse(localBuildProperty("olcbox.cryptKeyV1").orEmpty())
// The private half of the key providers hide links with (HiddenLinks, crypt2).
val olcboxCryptKeyV2 = providers.environmentVariable("OLCBOX_CRYPT_KEY_V2")
    .orElse(localBuildProperty("olcbox.cryptKeyV2").orEmpty())
val olcboxAdminPassSha256 = providers.environmentVariable("OLCBOX_ADMIN_PASS_SHA256")
    .orElse(localBuildProperty("olcbox.adminPassSha256").orEmpty())
// Where the app asks what a partner's opaque link points at. Not a secret —
// overridable only so a test build can aim at something other than production.
val olcboxResolverBase = providers.environmentVariable("OLCBOX_RESOLVER_BASE")
    .orElse(localBuildProperty("olcbox.resolverBase") ?: "https://proofkit.org/api/v1")
val generatedAppInfoDir = layout.buildDirectory.dir("generated/source/olcboxAppInfo/commonMain")

abstract class GenerateAppInfoTask : DefaultTask() {
    @get:Input
    abstract val version: Property<String>

    /** Short git SHA (`*` when the tree was dirty), or "local". */
    @get:Input
    abstract val buildId: Property<String>

    @get:Input
    abstract val cryptKeyV1: Property<String>

    @get:Input
    abstract val cryptKeyV2: Property<String>

    @get:Input
    abstract val adminPassSha256: Property<String>

    @get:Input
    abstract val resolverBase: Property<String>

    /** True for an Xcode Release build — an archive headed for the App Store. */
    @get:Input
    abstract val shippingBuild: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        // Never the values: one is a secret, and the other is a hash of one. The
        // point is only that a build which quietly disabled a feature says so.
        logger.lifecycle(
            "olcbox app info: crypt1 " +
                (if (cryptKeyV1.get().isBlank()) "OFF (no key — crypt1 links will not import)" else "ON") +
                ", crypt2 " + (if (cryptKeyV2.get().isBlank()) "OFF" else "ON") +
                ", admin gate " + (if (adminPassSha256.get().isBlank()) "OFF" else "ON")
        )

        // A line in a build log is enough for a debug build and not nearly enough
        // for an archive: Xcode buries it, nobody reads it, and the app ships with
        // a feature quietly missing. release.yml already refuses to build without
        // these; an Xcode archive is the same release by another route, so it
        // refuses too. Debug builds stay permissive — a simulator run needs
        // neither.
        if (shippingBuild.get()) {
            // Only the crypt key stops a release. Without it, a crypt1 link
            // reports "No valid ProofKit config found" — a feature that looks
            // broken rather than absent, and nothing in the app says why.
            require(cryptKeyV1.get().isNotBlank()) {
                "Release build is missing olcbox.cryptKeyV1 — crypt1 links would not " +
                    "import, and the app would give no reason. Put it in " +
                    "local.properties (gitignored) or export OLCBOX_CRYPT_KEY_V1."
            }

            // The admin hash is a warning, not a failure.
            //
            // It reads like the more dangerous omission and is the opposite:
            // `plumbingVisible` is `gate.enabled && unlocked`, so a build with no
            // hash hides the per-location editor and "create custom location"
            // permanently rather than until seven taps. What an ungated build
            // actually exposes is the SOCKS5 proxy row. Refusing to build over
            // that stopped a release for a configuration that is stricter than
            // the one it was insisting on.
            if (adminPassSha256.get().isBlank()) {
                logger.warn(
                    "olcbox: release build with no admin gate. The 7-tap unlock does " +
                        "nothing; the per-location configurator stays hidden, and the " +
                        "SOCKS5 proxy row is visible. Set olcbox.adminPassSha256 to gate it."
                )
            }
        }
        val packageDir = outputDir.get().asFile.resolve("org/olcbox/app")
        packageDir.mkdirs()
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        packageDir.resolve("GeneratedAppInfo.kt").writeText(
            """
            package org.olcbox.app

            internal object GeneratedAppInfo {
                const val NAME: String = "olcbox"
                const val VERSION: String = "${esc(version.get())}"
                const val BUILD: String = "${esc(buildId.get())}"
                const val CRYPT_KEY_V1: String = "${esc(cryptKeyV1.get())}"
                const val CRYPT_KEY_V2: String = "${esc(cryptKeyV2.get())}"
                const val ADMIN_PASS_SHA256: String = "${esc(adminPassSha256.get())}"
                const val RESOLVER_BASE: String = "${esc(resolverBase.get())}"
            }
            """.trimIndent() + "\n"
        )
    }
}

// Xcode exports CONFIGURATION into the build phase that calls Gradle, so this is
// how an archive announces itself. Absent (a plain `./gradlew` run) is not an
// archive, and neither is Debug.
val xcodeIsReleaseBuild = providers.environmentVariable("CONFIGURATION")
    .map { it.equals("Release", ignoreCase = true) }
    .orElse(false)

val generateAppInfo by tasks.registering(GenerateAppInfoTask::class) {
    version.set(olcboxVersionValue)
    buildId.set(olcboxBuildIdValue)
    cryptKeyV1.set(olcboxCryptKeyV1)
    cryptKeyV2.set(olcboxCryptKeyV2)
    adminPassSha256.set(olcboxAdminPassSha256)
    resolverBase.set(olcboxResolverBase)
    shippingBuild.set(xcodeIsReleaseBuild)
    outputDir.set(generatedAppInfoDir)
}

// The core pin at run time. scripts/ghostlane-core-pin.sh names the one commit of
// the Rust core; the log's head and the exported core section say it, so every
// platform's build needs it as a constant. Made here from that file at each
// build, never a hand-kept copy: moving the pin moves this with no other step.
abstract class GenerateCorePinTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pinFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val commit = pinFile.get().asFile.readLines()
            .firstOrNull { it.startsWith("GHOSTLANE_CORE_COMMIT=") }
            ?.substringAfter('=')?.trim()?.trim('"')
        if (commit == null || !Regex("[0-9a-f]{40}").matches(commit)) {
            throw GradleException("${pinFile.get().asFile.path} must hold one 40-hex GHOSTLANE_CORE_COMMIT=, found: $commit")
        }
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val dir = out.resolve("org/olcbox/app/log")
        dir.mkdirs()
        dir.resolve("CorePin.kt").writeText(
            "// Made by the build from scripts/ghostlane-core-pin.sh. Not kept in git and not edited.\n" +
                "package org.olcbox.app.log\n\n" +
                "/** The commit of the Rust core this build was made against. */\n" +
                "object CorePin {\n    const val COMMIT: String = \"$commit\"\n}\n"
        )
    }
}

val generateCorePin by tasks.registering(GenerateCorePinTask::class) {
    pinFile.set(rootProject.layout.projectDirectory.file("scripts/ghostlane-core-pin.sh"))
    outputDir.set(layout.buildDirectory.dir("generated/source/corePin/commonMain"))
}

// The Rust core's config writer (net/core) has one file per kind of line under
// net/core/lines, and beside the tests a fixture and a surface fragment per
// kind. Something has to name them all: which kind a link belongs to is asked
// of every kind. Common Kotlin cannot look a directory up when it runs, and a
// list kept by hand is one file that every new kind would edit, several of them
// at a time. So the list is made here from the directory: a new kind of line
// is new files there and nothing else.
//
// For each list, the objects declared by the files whose names end with the
// list's suffix: a file `Trojan.kt` declares `object Trojan`, a file
// `TrojanFixture.kt` declares `object TrojanFixture`.
abstract class GenerateCoreIndexTask : DefaultTask() {
    /** The `lines` directory the index is made of. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val linesDir: DirectoryProperty

    /** One list each: `<name of the val>|<type of its elements>|<what a file's name ends with, before .kt>`. */
    @get:Input
    abstract val lists: ListProperty<String>

    /** The package of the objects under [linesDir]. */
    @get:Input
    abstract val linesPackage: Property<String>

    /** The package the index is written in. */
    @get:Input
    abstract val indexPackage: Property<String>

    @get:Input
    abstract val fileName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val dir = linesDir.get().asFile
        val files = dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".kt") }.sortedBy { it.name }
        val text = StringBuilder()
        text.append("// Made by the build from the files of ").append(dir.name).append("/ (")
            .append(linesPackage.get()).append("). Not kept in git and not edited: add a file there.\n")
        text.append("package ").append(indexPackage.get()).append("\n")
        for (list in lists.get()) {
            val parts = list.split('|')
            if (parts.size != 3) throw GradleException("a list is name|type|suffix: $list")
            val objects = files.filter { it.name.removeSuffix(".kt").endsWith(parts[2]) }.map { file ->
                val name = file.name.removeSuffix(".kt")
                if (!Regex("\\bobject\\s+" + Regex.escape(name) + "\\b").containsMatchIn(file.readText())) {
                    throw GradleException("${file.path} must declare `object $name`: the index of ${dir.name}/ names each file's object")
                }
                name
            }
            text.append("\ninternal val ").append(parts[0]).append(": List<").append(parts[1]).append("> = listOf(\n")
            objects.forEach { text.append("    ").append(linesPackage.get()).append('.').append(it).append(",\n") }
            text.append(")\n")
        }
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val packageDir = out.resolve(indexPackage.get().replace('.', '/'))
        packageDir.mkdirs()
        packageDir.resolve(fileName.get()).writeText(text.toString())
    }
}

val generateCoreLineIndex by tasks.registering(GenerateCoreIndexTask::class) {
    linesDir.set(layout.projectDirectory.dir("src/commonMain/kotlin/org/olcbox/app/net/core/lines"))
    lists.set(listOf("coreLineIndex|org.olcbox.app.net.core.CoreLine|"))
    linesPackage.set("org.olcbox.app.net.core.lines")
    indexPackage.set("org.olcbox.app.net.core.index")
    fileName.set("CoreLineIndex.kt")
    outputDir.set(layout.buildDirectory.dir("generated/source/coreLineIndex/commonMain"))
}

val generateCoreTestIndex by tasks.registering(GenerateCoreIndexTask::class) {
    linesDir.set(layout.projectDirectory.dir("src/commonTest/kotlin/org/olcbox/app/net/core/lines"))
    lists.set(
        listOf(
            "coreFixtureIndex|org.olcbox.app.net.core.CoreLineFixture|Fixture",
            "coreSurfaceIndex|org.olcbox.app.net.CoreSurfaceFragment|Surface",
        )
    )
    linesPackage.set("org.olcbox.app.net.core.lines")
    indexPackage.set("org.olcbox.app.net.core.index")
    fileName.set("CoreTestIndex.kt")
    outputDir.set(layout.buildDirectory.dir("generated/source/coreTestIndex/commonTest"))
}

kotlin {
    // `expect`/`actual` classes are still marked Beta, and the compiler says so
    // on every build for PlatformCrypto — which is an `expect object` on purpose
    // and is not going to stop being one. The flag is the documented way to
    // accept that, and the warning it removes was drowning the ones worth
    // reading. See KT-61573.
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "org.olcbox.app.sharedui"
        compileSdk {
            version = release(37) { minorApiLevel = 1 }
        }
        minSdk = 24

        // AGP's Kotlin Multiplatform library plugin does not package Compose
        // resources unless Android resource processing is enabled explicitly.
        // RuleSets and XrayGeodata load their bundled files through Res.readBytes;
        // without this switch an installed APK crashes on connect with
        // MissingResourceException even though the JVM resource tests pass.
        androidResources.enable = true

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    macosArm64()
    iosArm64()
    iosSimulatorArm64()

    // Declaring any dependsOn by hand switches the default hierarchy template
    // off, and it takes appleMain/iosMain with it — every expect in commonMain
    // loses its iOS actual at once, which reads as the actuals having vanished
    // rather than as the tree they hang from having been unplugged. Re-applying
    // it explicitly is the documented way to keep both.
    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain {
            kotlin.srcDir(generateAppInfo)
            kotlin.srcDir(generateCoreLineIndex)
            kotlin.srcDir(generateCorePin)
        }
        commonTest {
            kotlin.srcDir(generateCoreTestIndex)
        }

        // The two JVM targets share one implementation of anything that is
        // plain java.* — path latency, so far. Written twice it would be two
        // measurements that drift, and the desktop one would be the one nobody
        // notices has stopped agreeing with the phone.
        val jvmAndroidMain by creating {
            dependsOn(commonMain.get())
        }
        jvmMain.get().dependsOn(jvmAndroidMain)
        androidMain.get().dependsOn(jvmAndroidMain)

        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.ui)
            implementation(libs.compose.ui.backhandler)
            api(libs.compose.foundation)
            api(libs.compose.resources)
            api(libs.compose.ui.tooling.preview)
            api(libs.compose.material3)

            // Core only: 864 KB against 36 MB for the extended set, which we
            // were carrying in full for sixteen icons. Those sixteen now live in
            // org.olcbox.app.ui.icons.PkIcons as their own path data.
            implementation(libs.compose.material.icons.core)
            implementation(libs.kermit)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.io.core)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.serialization)
            implementation(libs.ktor.serialization.json)
            implementation(libs.ktor.client.logging)
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.runtime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.snakeyaml.engine.kmp)
            implementation(libs.multiplatformSettings)
            implementation(libs.kstore)
            implementation(libs.materialKolor)
            implementation(libs.androidx.datastore.preferences)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        jvmTest.dependencies {
            implementation(libs.navigationevent.compose)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activityCompose)
            implementation(libs.androidx.core)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
            // See androidx-appcompat / androidx-fragment in libs.versions.toml.
            implementation(libs.androidx.appcompat)
            implementation(libs.androidx.fragment)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kstore.file)
            implementation(libs.zxing.core)
        }

        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kstore.file)
            implementation(libs.jna)
            // The Linux tray icon (LinuxTray).
            implementation(libs.dbus.java.core)
            implementation(libs.dbus.java.transport.unix)
        }

        jvmTest.dependencies {
            // Already in the app, under Compose's back handling; named here so a
            // test can send the step back that a window sends for Escape.
            implementation("org.jetbrains.androidx.navigationevent:navigationevent-compose:1.1.0")
        }

        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.kstore.file)
        }

        macosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.kstore.file)
        }
    }

    targets
        .withType<KotlinNativeTarget>()
        .matching { it.konanTarget.family.isAppleFamily }
        .configureEach {
            binaries {
                framework {
                    baseName = "SharedUI"
                    isStatic = true
                    // Said outright rather than inferred. Kotlin/Native derives a
                    // bundle ID from the common package prefix of what it exports,
                    // cannot always find one, and then warns on every single build
                    // that it fell back to the bundle *name*. A framework going
                    // into an App Store submission should carry an identifier
                    // someone chose.
                    binaryOption("bundleId", "org.proofkit.app.SharedUI")
                }
            }
        }
}

// The router export dump test writes sing-box and Xray configs for `sing-box check`
// and `xray run -test` (pr-checks). Declared as outputs so that a
// build-cache hit restores them: otherwise the cached test is skipped, writes
// nothing, and the check that follows finds an empty directory.
// The desktop checks (scripts/desktop-checks) build the engine and hev-socks5-tunnel
// and name them in GHOSTLANE_ENGINE_BINARY and HEV_SOCKS5_TUNNEL_BINARY. A run with
// root (Linux) or as an administrator (Windows) uses only a program with the hash
// of the one this build bundles, read from the class path as
// `native/<name>`; the tests carry no such resources, so the built programs are put
// there for the run (only the variables that are set, and for the tests only).
val checkNativeResources = layout.buildDirectory.dir("check-native-resources")
val stageCheckNative = tasks.register<Copy>("stageCheckNative") {
    into(checkNativeResources.map { it.dir("native") })
    val arch = if (System.getProperty("os.arch") in listOf("aarch64", "arm64")) "arm64" else "amd64"
    val engineName = if (System.getProperty("os.name").startsWith("Windows")) "ghostlane-engine.exe" else "ghostlane-engine"
    providers.environmentVariable("HEV_SOCKS5_TUNNEL_BINARY").orNull?.takeIf { it.isNotBlank() }?.let { binary ->
        from(binary) { rename { "hev-socks5-tunnel-linux-$arch" } }
    }
    providers.environmentVariable("GHOSTLANE_ENGINE_BINARY").orNull?.takeIf { it.isNotBlank() }?.let { binary ->
        from(binary) { rename { engineName } }
    }
    // Windows's hev.exe and wintun.dll, for a check that runs the app's own manager.
    providers.environmentVariable("HEV_WINDOWS_DIR").orNull?.takeIf { it.isNotBlank() }?.let { directory ->
        from(directory) { include("hev.exe", "wintun.dll") }
    }
}

tasks.withType<org.gradle.api.tasks.testing.Test>().matching { it.name == "jvmTest" }.configureEach {
    outputs.dir(layout.buildDirectory.dir("singbox-configs"))
    outputs.dir(layout.buildDirectory.dir("xray-configs"))
    dependsOn(stageCheckNative)
    classpath += files(checkNativeResources)
    // The fonts of flags the Windows and Linux packages carry; see desktopApp/build.gradle.kts.
    classpath += files(rootProject.layout.projectDirectory.dir("desktopApp/carried"))
    // OlcboxVpnServiceNativeRunTest reads the Android service's source, which
    // nothing these tests are compiled from or run with is built from. Named as
    // an input, a change to that file alone runs them again; otherwise they are
    // found up to date, or in the build cache, and the change is not read.
    inputs.file(layout.projectDirectory.file("src/androidMain/kotlin/org/olcbox/app/vpn/service/OlcboxVpnService.kt"))
        .withPropertyName("androidVpnServiceSource")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // AndroidSystemSourceTest reads what Android reads of the app.
    inputs.dir(rootProject.layout.projectDirectory.dir("androidApp/src/main/res"))
        .withPropertyName("androidAppResources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(
        rootProject.layout.projectDirectory.file("androidApp/src/main/AndroidManifest.xml"),
        rootProject.layout.projectDirectory.file("androidApp/src/main/kotlin/org/olcbox/app/AppActivity.kt"),
        rootProject.layout.projectDirectory.file("androidApp/src/main/kotlin/org/olcbox/app/QuickSettingsTileService.kt"),
        layout.projectDirectory.file("src/androidMain/kotlin/org/olcbox/app/vpn/ExpiryNotifier.kt"),
        layout.projectDirectory.file("src/androidMain/kotlin/org/olcbox/app/vpn/service/engine/RustEngineSession.kt"),
        layout.projectDirectory.file("src/androidMain/kotlin/org/olcbox/app/ui/activities/QrScannerActivity.kt")
    ).withPropertyName("androidSystemSources").withPathSensitivity(PathSensitivity.RELATIVE)
    // The same for WindowsInstallerScriptTest and the script of the Windows installers.
    inputs.file(rootProject.layout.projectDirectory.file("scripts/windows-msi.ps1"))
        .withPropertyName("windowsInstallerScript")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // And for the tests of the window's icon and of the class a Linux desktop
    // knows the window by: the art, and the three files that name the class.
    inputs.files(
        listOf(
            "desktopApp/appIcons/WindowsIcon.ico",
            "desktopApp/build.gradle.kts",
            "desktopApp/gradle/native-linux.gradle.kts",
            "desktopApp/src/main/kotlin/main.kt"
        ).map { rootProject.layout.projectDirectory.file(it) }
    )
        .withPropertyName("desktopWindowFiles")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // What a failed test said, and not only the line it said it on: the checks
    // keep the log and no report.
    testLogging { exceptionFormat = TestExceptionFormat.FULL }
    // The tests read the English screen (LocalizationTest switches language itself),
    // so a machine set to another language must not change what they see.
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    // The certificate of a desktop check's own server (scripts/desktop-checks/windows-engine.sh). Not by
    // JAVA_TOOL_OPTIONS: with that set the app does not start its tunnel on Windows.
    providers.environmentVariable("DESKTOP_CHECK_TRUST").orNull?.let {
        systemProperty("javax.net.ssl.trustStore", it)
        systemProperty("javax.net.ssl.trustStorePassword", "changeit")
        systemProperty("javax.net.ssl.trustStoreType", "PKCS12")
    }

    // The layout tests measure text, and a text is as wide as its font. What the
    // app's own fonts do not cover — Cyrillic in the display face, for one — is
    // drawn in whatever the machine has, which is one font on this runner and
    // another on the next, and a test that passes by the width of a stranger's
    // font is not a test. With fontconfig shown the app's fonts and no others,
    // every Linux machine measures the same letters. (A Mac has no fontconfig and
    // falls back as a Mac does.)
    //
    // A picture made for a person to look at (the store's screenshots) may name
    // one more directory: a font with emoji in it, which the app's own do not
    // have and every phone does, so that a flag is a flag on the picture. It is
    // never set for a run that measures.
    val testFonts = layout.buildDirectory.dir("test-fonts")
    val appFonts = layout.projectDirectory.dir("src/commonMain/composeResources/font")
    val pictureFonts = providers.environmentVariable("OLCBOX_RENDER_FONTS").orNull?.takeIf { it.isNotBlank() }
    doFirst {
        val dir = testFonts.get().asFile.apply { mkdirs() }
        val more = pictureFonts?.let { "\n              <dir>$it</dir>" }.orEmpty()
        dir.resolve("fonts.conf").writeText(
            """
            <?xml version="1.0"?>
            <!DOCTYPE fontconfig SYSTEM "fonts.dtd">
            <fontconfig>
              <dir>${appFonts.asFile.absolutePath}</dir>$more
              <cachedir>${dir.resolve("cache").absolutePath}</cachedir>
            </fontconfig>
            """.trimIndent() + "\n"
        )
    }
    environment("FONTCONFIG_FILE", testFonts.get().asFile.resolve("fonts.conf").absolutePath)
}
