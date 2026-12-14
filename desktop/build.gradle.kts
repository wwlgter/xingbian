import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
    id("org.jetbrains.compose") version "1.10.3"
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
}

// 引擎是纯 Java 的，直接按源码目录挂进来 —— 手机端和桌面端跑的是同一份转换逻辑，
// 不用发版、不用同步，改一处两边都生效。
sourceSets["main"].java.srcDir("../engine/src/main/java")

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(17)
}

compose.desktop {
    application {
        mainClass = "io.github.wwlgter.xingbian.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Xingbian"
            packageVersion = "1.0.0"
            description = "形变 · 音视频格式转换"
            vendor = "wwlgter"
            copyright = "GPL-3.0"

            windows {
                menu = true
                shortcut = true
                perUserInstall = true
                dirChooser = true
                // 固定升级 UUID，后续版本才能覆盖安装而不是并存
                upgradeUuid = "9f2c1e64-3b7a-4d15-8c22-6a1f5e0b7d31"
            }

            // ffmpeg.exe 由 CI 下好放进 src/main/resources/ffmpeg/，运行时解出来用
            includeAllModules = true
        }
    }
}
