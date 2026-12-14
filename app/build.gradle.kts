plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.wwlgter.xingbian"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.wwlgter.xingbian"
        minSdk = 29
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"
        // ffmpeg-kit 8.1.9 只提供 arm64-v8a 和 x86_64 两种原生库（我解开 AAR 确认过，
        // 里面只有 jni/arm64-v8a 和 jni/x86_64）。armeabi-v7a 没有对应的 so，
        // 带上它只会得到一个装了必崩的包，所以不带。
        //   arm64-v8a  → 2017 年以后几乎所有手机
        //   x86_64     → 模拟器、Chromebook、Windows 子系统
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }

    // 按 ABI 拆包：每个包只带自己那份 so，体积减半，下载快
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

dependencies {
    implementation(project(":engine"))

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // ffmpeg-kit 原项目 2025-01 归档、4 月从 Maven Central 下架。
    // 这是社区维护的续作：同包名同 API，只换 groupId；FFmpeg 8.1.9，SDK 35，16KB 页对齐。
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9")
}
