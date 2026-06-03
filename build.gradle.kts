plugins {
    id("org.jetbrains.kotlin.jvm") version "2.3.0"
    id("org.jetbrains.intellij.platform") version "2.5.0"
}

group = "com.marketwatcher"
version = "1.0.0"

// 不使用 jvmToolchain（会触发 Gradle Toolchain 探测，扫不到非标准路径的 JDK）
// 通过 gradle.properties 的 org.gradle.java.home 直接指定 JDK 21 路径
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

repositories {
    // 阿里云 Maven 镜像（国内速度快）
    maven("https://maven.aliyun.com/repository/central")
    maven("https://maven.aliyun.com/repository/google")
    maven("https://maven.aliyun.com/repository/gradle-plugin")
    maven("https://maven.aliyun.com/repository/public")
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        // 直接使用本地已安装的 IDEA 2026.1，跳过 300MB SDK 下载
        local("D:/soft/JetBrains/IntelliJ IDEA 2026.1")
        // instrumentationTools() 需要额外的 JDK 环境，暂时移除避免路径冲突
    }

    // OkHttp：高性能 HTTP 客户端
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Gson：轻量 JSON 解析
    implementation("com.google.code.gson:gson:2.10.1")
}

intellijPlatform {
    pluginConfiguration {
        id = "com.marketwatcher.stock-watcher"
        name = "Market Watcher"
        version = "1.0.0"
        description = "Quietly monitor your stocks and funds right inside the IDE."
        ideaVersion {
            sinceBuild = "261"
            untilBuild = provider { null }
        }
    }
    buildSearchableOptions = false
}

tasks {
    withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        }
    }
    // 禁用字节码增强任务（需要额外 JDK 环境，功能性插件不需要）
    named("instrumentCode") { enabled = false }
    named("instrumentTestCode") { enabled = false }
}
