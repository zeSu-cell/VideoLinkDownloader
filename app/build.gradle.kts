plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.zesucell.videolinkdownloader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.zesucell.videolinkdownloader"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        // This app targets current Android phones; avoid packaging unused 32-bit native libraries.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Produce an ARM64-only APK instead of a universal APK containing every CPU architecture.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val media3Version = "1.7.1"
    implementation("androidx.media3:media3-common:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("androidx.media3:media3-transformer:$media3Version")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    // On-device LaMa inpainting runtime (model is downloaded only when AI repair is first used).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.18.0")
}
