plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// 这个模块是纯 Java，不许出现任何 Android 引用 —— 桌面端要靠它复用全部转换逻辑。
tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    // 用 -source 8 兼容性编译：Android 和桌面端都能吃
    options.release.set(8)
}
