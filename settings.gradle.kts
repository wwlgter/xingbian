pluginManagement {
    repositories {
        google()
        mavenCentral()
        // Maven Central 偶尔会返回 429（请求过多），加两个镜像兜底
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/google")
    }
}
rootProject.name = "xingbian"
include(":engine")
include(":app")
