plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "top.webchangming.yimubook.hook"
    compileSdk = 34

    defaultConfig {
        applicationId = "top.webchangming.yimubook.hook"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.1-probe"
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
}

dependencies {
    // 必须是 compileOnly：
    // LSPosed 运行时会注入它自己的 Xposed API。
    // 若把 de.robv.android.xposed 下的类打进 APK，
    // HookEntry 实现的就是 APK 自带的那份接口，
    // 框架 instanceof 判断失败，模块会被静默跳过（日志一片空白）。
    // 用本地文件依赖但强制指定为普通 jar，避免 AGP 走 android-classes 转换
    compileOnly(files("xposed-stub/xposed-api-stub.jar")) {
        attributes {
            attribute(Attribute.of("artifactType", String::class.java), "jar")
            attribute(Attribute.of("org.gradle.libraryelements", String::class.java), "jar")
            attribute(Attribute.of("org.gradle.usage", String::class.java), "java-api")
        }
    }
}