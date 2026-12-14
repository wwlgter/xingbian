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

tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask> {
    jvmArgs += listOf("-Dfile.encoding=UTF-8")
}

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
            // jpackage 会用系统代码页读参数文件（Windows 上不是 UTF-8），
            // 这里写中文会报 "Input length = 1"。所以打包元数据只用 ASCII，
            // 界面上显示的中文在运行时由代码给出，不受影响。
            description = "Xingbian - media format converter"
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
