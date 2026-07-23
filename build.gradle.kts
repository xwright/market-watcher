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

// 统一 Kotlin stdlib 版本：插件用 Kotlin 2.3.0 编译，但 okhttp 传递依赖带来
// kotlin-stdlib-jdk7/jdk8 的 1.9.10，造成 zip 内 2.3.0 与 1.9.10 混用。
// 强制全部对齐到 2.3.0，避免不同 IDE 平台下因 kotlin.* 链接版本不一致而
// 出现 NoSuchMethodError / 类加载异常（表现为「抓取失败 / 启动即崩」）。
configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:2.3.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.3.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.3.0")
    }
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

    // 发行包根目录必须包含 META-INF/plugin.xml：
    // 部分 PhpStorm/WebStorm 版本不会回退读取主 jar 内的描述符，缺少根 plugin.xml 会导致插件无法被识别/加载。
    // intellij-platform 在本项目配置下未自动放置根 plugin.xml，这里从 patchPluginXml 产物显式注入。
    withType<AbstractArchiveTask>().configureEach {
        if (name == "buildPlugin") {
            from(layout.buildDirectory.file("tmp/patchPluginXml/plugin.xml")) {
                into("META-INF")
            }
        }
    }
}
