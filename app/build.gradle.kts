import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// appVersion lives in gradle.properties (override with -PappVersion=1.2.0).
// versionCode = major·10000 + minor·100 + patch, so 1.1.0 → 10100; it must only ever grow.
val appVersion: String = providers.gradleProperty("appVersion").get()
val appVersionCode: Int = Regex("""(\d+)\.(\d{1,2})\.(\d{1,2})""").matchEntire(appVersion)
    ?.destructured?.let { (major, minor, patch) -> major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt() }
    ?: error("appVersion '$appVersion' is not MAJOR.MINOR.PATCH (minor and patch below 100)")

// Release signing: keystore.properties (gitignored) in the project root, else the environment
// variables KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD. There is deliberately
// no fallback to the debug key: an APK signed with another key cannot update installed copies.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun signingProp(key: String, env: String): String? =
    keystoreProps.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable(env).orNull?.takeIf { it.isNotBlank() }
val releaseSigning: Map<String, String?> = mapOf(
    "storeFile" to signingProp("storeFile", "KEYSTORE_FILE"),
    "storePassword" to signingProp("storePassword", "KEYSTORE_PASSWORD"),
    "keyAlias" to signingProp("keyAlias", "KEY_ALIAS"),
    "keyPassword" to signingProp("keyPassword", "KEY_PASSWORD"),
)

android {
    namespace = "cz.jan.ytsaver"
    // Coil 3.7 (and the Compose 1.13 / core 1.19 it pulls in) requires compiling against
    // API 37.1+. targetSdk stays 36, so runtime behaviour is unchanged.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "cz.jan.ytsaver"
        minSdk = 29
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
        // Only 64-bit ARM: the bundled Python and FFmpeg are large per ABI.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        create("release") {
            storeFile = releaseSigning["storeFile"]?.let { file(it) }
            storePassword = releaseSigning["storePassword"]
            keyAlias = releaseSigning["keyAlias"]
            keyPassword = releaseSigning["keyPassword"]
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            // The optimize defaults are required (Jackson in youtubedl-android breaks without them);
            // proguard-rules.pro keeps what youtubedl-android loads by reflection.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    lint {
        // assembleRelease runs lintVitalRelease (fatal checks only) and stops on a fatal issue.
        checkReleaseBuilds = true
        abortOnError = true
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // youtubedl-android runs libpython.so / libffmpeg.so as executables and unzips
        // libpython.zip.so / libffmpeg.zip.so from nativeLibraryDir, so the .so files
        // must be extracted at install time (android:extractNativeLibs="true").
        jniLibs.useLegacyPackaging = true
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.coroutines.android)
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.palette)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    testImplementation(libs.junit)
    // android.jar only has org.json stubs that throw on the JVM; the real jar replaces them.
    testImplementation(libs.json)
}

// Fails a release build up front with a clear message instead of signing with anything else.
val checkReleaseSigning = tasks.register("checkReleaseSigning") {
    val missing = releaseSigning.filterValues { it == null }.keys.toList()
    doLast {
        if (missing.isNotEmpty()) throw GradleException(
            "Release signing is not configured (missing: ${missing.joinToString()}). Create " +
                "keystore.properties in the project root with storeFile, storePassword, keyAlias and " +
                "keyPassword, or set KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD."
        )
    }
}
tasks.matching { it.name == "validateSigningRelease" }.configureEach { dependsOn(checkReleaseSigning) }

// assembleRelease → dist/ytsaver.apk (the asset published on GitHub Releases) and
// dist/ytsaver-mapping.txt (decodes obfuscated stack traces with retrace).
val copyReleaseApk = tasks.register<Copy>("copyReleaseApk") {
    from(layout.buildDirectory.file("outputs/apk/release/app-release.apk")) { rename { "ytsaver.apk" } }
    from(layout.buildDirectory.file("outputs/mapping/release/mapping.txt")) { rename { "ytsaver-mapping.txt" } }
    into(rootProject.layout.projectDirectory.dir("dist"))
}

tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(copyReleaseApk) }

// Debug builds get their own name so they never overwrite the release APK in dist/.
val copyDebugApk = tasks.register<Copy>("copyDebugApk") {
    from(layout.buildDirectory.dir("outputs/apk/debug")) { include("*.apk") }
    into(rootProject.layout.projectDirectory.dir("dist"))
    rename { "ytsaver-debug.apk" }
}

tasks.matching { it.name == "assembleDebug" }.configureEach { finalizedBy(copyDebugApk) }
