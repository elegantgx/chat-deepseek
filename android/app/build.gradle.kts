plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 临时的真机联调开关：只有显式传入 -PverifyApiKey=... 才会把 Key 编进 BuildConfig。
// 不传就是空串，自检会跳过数据面那一段；仓库里不留任何 Key。
val verifyApiKey = providers.gradleProperty("verifyApiKey").getOrElse("")

android {
    namespace = "com.elegantgx.deepseek"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.elegantgx.deepseek"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.5-official0.1.4"
        // 只出 arm64；Go 后端和 WebView 都不需要 32 位。
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        getByName("debug") {
            // 自检用的 Key 只进 debug 变体；release 连这个字段都不存在，也就无从泄漏。
            buildConfigField("String", "VERIFY_API_KEY", "\"$verifyApiKey\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            // Go 二进制以 .so 形式随包发出，必须解压到 nativeLibraryDir 才有执行权限；
            // 同时禁止 AGP 用 NDK strip 改写它（它不是 C 库）。
            useLegacyPackaging = true
            keepDebugSymbols += "**/libchatd.so"
        }
    }
}
