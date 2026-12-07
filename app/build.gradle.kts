import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val isBundleTask = gradle.startParameter.taskNames.any { it.contains("bundle", ignoreCase = true) }

android {
    namespace = "com.halalblur.app"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.wrenchtopia.halalblur"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.1"
    }

    // One APK per CPU type (arm64 covers nearly all current phones) plus a universal APK.
    // Disabled for AAB bundle tasks because Play App Signing handles ABI splits automatically.
    splits {
        abi {
            isEnable = !isBundleTask
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // MediaPipe memory-maps .tflite files straight from the APK, so they must stay uncompressed.
    androidResources { noCompress += listOf("tflite", "onnx") }

    // ONNX Runtime and MediaPipe ship large native libraries for three ABIs; compressing them
    // keeps the single universal APK small enough to share. For AABs, keep them uncompressed
    // for Play Store and Android 15+/16 16 KB page-size compatibility.
    packaging { jniLibs { useLegacyPackaging = !isBundleTask } }

    testOptions { unitTests.isReturnDefaultValues = true }
}

// Unit tests run the real ONNX models on the desktop JVM build of ONNX Runtime,
// so the Android build of the same library is kept off the test runtime classpath.
configurations.configureEach {
    if (name.endsWith("UnitTestRuntimeClasspath")) {
        exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.35")

    testImplementation("junit:junit:4.13.2")
    // 1.23.2 is the last desktop build that also runs on Intel Macs.
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.23.2")
}
