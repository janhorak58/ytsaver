plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "cz.jan.ytsaver"
    compileSdk = 36

    defaultConfig {
        applicationId = "cz.jan.ytsaver"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        // Only 64-bit ARM: the bundled Python and FFmpeg are large per ABI.
        ndk { abiFilters += "arm64-v8a" }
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
}

val copyDebugApk = tasks.register<Copy>("copyDebugApk") {
    from(layout.buildDirectory.dir("outputs/apk/debug")) { include("*.apk") }
    into(rootProject.layout.projectDirectory.dir("dist"))
    rename { "ytsaver.apk" }
}

tasks.matching { it.name == "assembleDebug" }.configureEach { finalizedBy(copyDebugApk) }
