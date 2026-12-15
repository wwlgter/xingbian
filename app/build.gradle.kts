plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    // Paparazzi：在 JVM 上把 Compose 界面渲染成 PNG，不需要模拟器。
    // 有了它我才能「看到」自己写的界面，而不是盲写。
    id("app.cash.paparazzi") version "1.3.5"
}

android {
    namespace = "io.github.wwlgter.xingbian"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.wwlgter.xingbian"
        minSdk = 29
        // targetSdk 必须是 29，不能是 35。
        // 原因：requestLegacyExternalStorage 这个兼容开关只在「目标版本正好等于 29」
        // 时才被系统承认。目标版本一旦 >= 30，Android 10 会强制启用分区存储，
        // 即使拿到 READ/WRITE_EXTERNAL_STORAGE，File.listFiles() 对别人创建的文件
        // 也会返回 null —— 表现就是文件列表一片空白。
        // 实测对照：旧版（targetSdk 29）在同一台手机能列出 /sdcard/Download 的 8 个目录，
        // 新版（targetSdk 35）同一个目录返回 0 项。
        // compileSdk 保持 35 不变，只是声明「我按 Android 10 的存储模型运行」。
        targetSdk = 29
        // 打包时用 compileSdk 35 的 API，但运行时按 29 的行为走，这是允许的。
        versionCode = 7
        versionName = "0.6.1"
        // ABI 由下面的 splits 决定（Gradle 不允许 abiFilters 和 splits 同时存在）。
        // ffmpeg-kit 8.1.9 只提供 arm64-v8a 和 x86_64 两种原生库——我解开 AAR 确认过，
        // 里面只有 jni/arm64-v8a 和 jni/x86_64。armeabi-v7a 没有对应的 so，
        // 带上它只会得到一个装了必崩的包，所以不带。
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

    // C++ 实时双耳预览（AAudio）
    ndkVersion = "26.1.10909125"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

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
    // 真 3D 渲染：Filament（Apache-2.0） + glTF 加载器 + ModelViewer 工具
    implementation("com.google.android.filament:filament-android:1.56.0")
    implementation("com.google.android.filament:gltfio-android:1.56.0")
    implementation("com.google.android.filament:filament-utils-android:1.56.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    // LocalLifecycleOwner（从系统设置页回到 App 时重新检查权限）
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // 图片/视频缩略图：Coil 是 Android 上最成熟的开源图片加载库，
    // 自带内存+磁盘缓存和异步解码，比自己写 Bitmap 缓存靠谱。
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")

    // ffmpeg-kit 原项目 2025-01 归档、4 月从 Maven Central 下架。
    // 这是社区维护的续作：同包名同 API，只换 groupId；FFmpeg 8.1.9，SDK 35，16KB 页对齐。
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9")
}
