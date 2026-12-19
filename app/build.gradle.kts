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
    /**
     * 关键：必须是 compileOnly。
     *
     * LSPosed 运行时会注入它自己的 Xposed API。
     * 若把 de/robv/android/xposed/** 打进 APK，
     * HookEntry 实现的就是 APK 自带的那份接口，
     * 框架 instanceof 判断失败 → 模块被静默跳过（日志一片空白）。
     */
    compileOnly(files("libs/xposed-api-stub.jar"))
}