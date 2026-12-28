import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.application)
}

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")

if (keystorePropertiesFile.exists()) {
    FileInputStream(keystorePropertiesFile).use { input ->
        keystoreProperties.load(input)
    }
}

val hasReleaseKeystore =
    keystorePropertiesFile.exists() &&
        listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
            .all { key -> !keystoreProperties.getProperty(key).isNullOrBlank() }
val olcboxVersion = providers.gradleProperty("olcbox.version").orElse("1.0.0")
val olcboxVersionCode = providers.gradleProperty("olcbox.versionCode")
    .map { it.toInt() }
    .orElse(1)
// The Rust core (scripts/build-ghostlane-core-android.sh):
// -PghostlaneCoreDir=<its output dir> packs libghostlane_core.so for each ABI and
// compiles the UniFFI bindings and RustCoreEngine into the app. A release never
// omits it. No Go library is packaged and the tunnel starts on the Rust core.
val ghostlaneCoreDir: File? = providers.gradleProperty("ghostlaneCoreDir").orNull
    ?.let { file(it) }
    ?.takeIf { it.resolve("jniLibs").isDirectory && it.resolve("kotlin").isDirectory }
// The external module (scripts/ext-module.sh fetch android): -PextModuleDir=<dir> packs
// <dir>/jniLibs/<abi>/libglext.so, a closed library the app looks up at run time
// (ExtModuleEngine). Without it the package carries none and the app is as it was.
// It is loaded through JNA, so it is only ever given together with the core.
val extModuleDir: File? = providers.gradleProperty("extModuleDir").orNull
    ?.let { file(it) }
    ?.takeIf { it.resolve("jniLibs").isDirectory }
require(extModuleDir == null || ghostlaneCoreDir != null) {
    "-PextModuleDir needs -PghostlaneCoreDir: the module is loaded through the core's JNA"
}
val defaultAndroidAbiFilters = listOf("armeabi-v7a", "arm64-v8a", "x86_64")
val androidAbiFilters = providers.gradleProperty("olcbox.android.abiFilters")
    .map { value ->
        value.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
    .getOrElse(defaultAndroidAbiFilters)

// -Polcbox.store=fdroid adds the `fdroid` flavor, for the build F-Droid makes from
// source (docs/fdroid/). Declared only when asked for: every other build keeps the
// two channels below and the task names CI calls.
val fdroidStore = providers.gradleProperty("olcbox.store").orNull == "fdroid"

require(androidAbiFilters.isNotEmpty()) {
    "olcbox.android.abiFilters must contain at least one Android ABI"
}

composeCompiler {
    // No Compose mapping file in a minified build.
    //
    // The plugin makes one for every minified variant — a table that turns the
    // group keys in a Compose stack trace back into names — and to make it,
    // downloads a tool with the compiler's own version:
    // org.jetbrains.kotlin:compose-group-mapping:2.4.10-375. That version is a
    // development build, and the repository that held it keeps development
    // builds for a while: on 2026-10-12 the tool was gone (404, with 2.4.10 and
    // the 2.4.2x builds listed beside the gap) while the compiler itself was
    // still there. The release build failed in its first twenty seconds,
    // resolving `composeMappingProducerClasspath`. It had gone on working until
    // then only because the runner kept the jar in a cache, and a cache lives a
    // week from its last use, which was the previous release.
    //
    // Nothing reads the table: the app turns no Compose diagnostic traces on, and
    // the R8 mapping that deobfuscates an ordinary stack trace is made as before.
    // The debug build and the pull-request checks never asked for the tool, which
    // is why they stayed green over a release build that could not start.
    //
    // The cure is a compiler that is a release rather than a build of one; this
    // is what lets a release be built until the pin moves.
    includeComposeMappingFile.set(false)
}

android {
    namespace = "org.olcbox.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = "28.2.13676358"

    defaultConfig {
        // Android 7. Compose Material 3 1.13 asks for it, and so does Google Play
        // while "automatic protection" is on for the app in its console: a bundle
        // below API 24 is refused at upload ("Play automatic protection requires a
        // minimum SDK version of 24 or higher"), in a step that may fail without
        // failing the release.
        minSdk = 24
        targetSdk = 37

        // org.proofkit.app, as on iOS: the olcbox id collided with every other
        // app built from olcbox on the same phone. The Kotlin namespace stays.
        applicationId = "org.proofkit.app"
        versionCode = olcboxVersionCode.get()
        versionName = olcboxVersion.get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += androidAbiFilters
        }
    }

    // One app, two channels. `github` is the build on the releases page and
    // updates itself from there, which is what REQUEST_INSTALL_PACKAGES is
    // for. `play` is the bundle Google Play distributes: Play owns updates and
    // refuses that permission — and QUERY_ALL_PACKAGES — at upload, before a
    // human looks (Device and Network Abuse; package visibility). Both are
    // removed in src/play/AndroidManifest.xml, and src/play/res overrides the
    // store_self_update bool so AppActivity builds no updater. Same
    // applicationId, version code and signing key on both, so a phone can move
    // between them and update. (Plain res files rather than resValue: AGP 9
    // ships with buildFeatures.resValues off.)
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
        }
        create("play") {
            dimension = "store"
        }
        // F-Droid owns updates: src/fdroid removes REQUEST_INSTALL_PACKAGES and
        // turns the self-updater off, as src/play does.
        if (fdroidStore) {
            create("fdroid") {
                dimension = "store"
            }
        }
    }

    // The list of dependencies AGP encrypts into a signed package for Google, which
    // nobody else can read; F-Droid asks for packages without it.
    if (fdroidStore) {
        dependenciesInfo {
            includeInApk = false
            includeInBundle = false
        }
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
            // -Polcbox.labSuffix=.rustlab: a lab build that installs next to the store app
            // (its own applicationId), for a phone test of the Rust core. Never on a release.
            providers.gradleProperty("olcbox.labSuffix").orNull?.let {
                applicationIdSuffix = it
                versionNameSuffix = "-" + it.trimStart('.')
            }

            isMinifyEnabled = false
            isShrinkResources = false
        }

        release {
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }

            isMinifyEnabled = true
            isShrinkResources = true

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("src/main/jniLibs", "jniLibs")
            if (extModuleDir != null) jniLibs.srcDir(extModuleDir.resolve("jniLibs"))
            if (ghostlaneCoreDir != null) {
                jniLibs.srcDir(ghostlaneCoreDir.resolve("jniLibs"))
                // AGP 9's built-in Kotlin compiles .kt only from the kotlin directories.
                kotlin.srcDir(ghostlaneCoreDir.resolve("kotlin"))
                kotlin.srcDir("src/rustcore/kotlin")
            }
        }
        // Stated explicitly rather than relying on the plugin default, so the
        // instrumented sources cannot silently stop being compiled.
        getByName("androidTest") {
            java.srcDirs("src/androidTest/kotlin")
            if (ghostlaneCoreDir != null) {
                kotlin.srcDir("src/androidTestRustcore/kotlin")
                java.srcDir("src/androidTestRustcore/java")
                manifest.srcFile("src/androidTestRustcore/AndroidManifest.xml")
            }
        }
        // CorePackagingTest answers the flip's questions on the JVM: what the
        // build defaults to, and what an APK/AAB handed to it actually carries.
        // PR Checks runs assembleDebug, not a device, so a test that needs an
        // emulator could not fail a red commit.
        getByName("test") {
            kotlin.srcDir("src/androidTest/kotlin")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // JNA 5.19.1's UniFFI bindings use Java 8 library classes that not every
        // supported Android has: on Android 6 every call failed with
        // NoClassDefFoundError: com.sun.jna.Structure$$ExternalSyntheticLambda1.
        isCoreLibraryDesugaringEnabled = true
    }

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/Android.mk")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

// In AGP 9.0+ Kotlin settings for Android are configured like this:
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":sharedUI"))
    implementation(libs.androidx.activityCompose)
    implementation(libs.androidx.datastore.preferences)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    // The Rust core's JNA (UniFFI bindings and the xray-ffi calls): the AAR carries
    // libjnidispatch.so for each ABI.
    if (ghostlaneCoreDir != null) {
        implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
        // The end-to-end test (src/androidTestRustcore) saves a profile with runBlocking.
        androidTestImplementation(libs.kotlinx.coroutines.android)
    }

    testImplementation("junit:junit:4.13.2")

    // Instrumented tests: the only way to exercise the packaged core binary the way
    // the app does — extracted into nativeLibraryDir and exec'd on a real Android.
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}

// The packaging test reads the build's own answers, not a copy kept in prose.
// A release can also point it at the APK and the AAB it is about to ship.
tasks.withType<Test>().configureEach {
    systemProperty("ghostlane.abis", androidAbiFilters.joinToString(","))
    listOf("apk", "aab", "symbols", "extmodule").forEach { key ->
        providers.gradleProperty("ghostlane.$key").orNull?.let { systemProperty("ghostlane.$key", it) }
    }
}

// Every ordinary Android build checks the flip, including PR Checks' assembleDebug.
// AGP creates the variant tasks after configuration, so match rather than name.
tasks.matching { it.name == "assembleGithubDebug" || it.name == "assemblePlayDebug" }
    .configureEach {
        finalizedBy("test${name.removePrefix("assemble")}UnitTest")
    }
