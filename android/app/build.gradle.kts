plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // KSP 是 Hilt 的注解处理器入口；它必须排在 hilt 之前。
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

// 临时的真机联调开关：只有显式传入 -PverifyApiKey=... 才会把 Key 编进 BuildConfig。
// 不传就是空串，自检会跳过数据面那一段；仓库里不留任何 Key。
val verifyApiKey = providers.gradleProperty("verifyApiKey").getOrElse("")

// 远程 HTTPS 联调：-PverifyRemoteOrigin=https://<host>。同样只进 debug 变体，
// 参数里不写账号密码——登录用的凭据由调用方决定，代码里不硬编码。
val verifyRemoteOrigin = providers.gradleProperty("verifyRemoteOrigin").getOrElse("")
// 远程登录用的**测试账号**（不是 owner）：留空就只验 TLS，不碰登录与 Key。
val verifyRemoteUser = providers.gradleProperty("verifyRemoteUser").getOrElse("")
val verifyRemotePass = providers.gradleProperty("verifyRemotePass").getOrElse("")

// ---------------------------------------------------------------------------
// Web 端 i18n → Android 字符串资源
//
// 生成器读 `src/i18n/zh.ts`、`en.ts`，写 `res/values/strings_web.xml`（英文）与
// `res/values-zh/strings_web.xml`（中文）。生成文件不手改，改文案改 src/i18n。
//
// **Node 是仓库既有的前置依赖**（README 要求 Node 22.12+，Web 构建、脚本与 Electron 都要它），
// 这里没有引入新的构建工具链。Node 22.12 需要显式开 `--experimental-strip-types` 才能
// import .ts；22.18/24 起默认开启，重复传这个开关是安全的。找不到 node 时构建会直接报
// 「node: not found」，这是有意的：宁可构建失败，也不让 APK 带着上一份陈旧的文案出包。
//
// inputs/outputs 让 Gradle 只在 zh.ts/en.ts/生成器变了以后重跑；clean 掉生成文件后，
// preBuild 会先把它们重建出来，再交给 AAPT 合并。
// ---------------------------------------------------------------------------
val repoRoot = rootProject.projectDir.parentFile
val nodeBinary = providers.gradleProperty("nodeBinary").getOrElse("node")
val genAndroidStrings = tasks.register<Exec>("genAndroidStrings") {
    description = "从 src/i18n/{zh,en}.ts 生成 Android strings_web.xml"
    group = "build"
    workingDir = repoRoot
    commandLine(
        nodeBinary,
        "--experimental-strip-types",
        "tools/gen-android-strings.mjs",
    )
    inputs.file(repoRoot.resolve("src/i18n/zh.ts"))
    inputs.file(repoRoot.resolve("src/i18n/en.ts"))
    inputs.file(repoRoot.resolve("tools/gen-android-strings.mjs"))
    outputs.file(repoRoot.resolve("android/app/src/main/res/values/strings_web.xml"))
    outputs.file(repoRoot.resolve("android/app/src/main/res/values-zh/strings_web.xml"))
}

// 生成资源必须先于资源合并与编译：clean build 时 res/ 里还没有这两个文件。
tasks.named("preBuild") { dependsOn(genAndroidStrings) }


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
        compose = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        getByName("debug") {
            // 自检用的 Key 只进 debug 变体；release 连这个字段都不存在，也就无从泄漏。
            buildConfigField("String", "VERIFY_API_KEY", "\"$verifyApiKey\"")
            buildConfigField("String", "VERIFY_REMOTE_ORIGIN", "\"$verifyRemoteOrigin\"")
            buildConfigField("String", "VERIFY_REMOTE_USER", "\"$verifyRemoteUser\"")
            buildConfigField("String", "VERIFY_REMOTE_PASS", "\"$verifyRemotePass\"")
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

dependencies {
    // 界面。Compose 一组版本由 BOM 统一，单独写版本只会和 BOM 打架。
    // 导航与 Hilt 的 Compose 集成不是「多装一个库」，是换掉两块手搓的样板（返回栈、ViewModel 注入）。
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.preview)
    debugImplementation(libs.androidx.compose.tooling)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // collectAsStateWithLifecycle：退到后台就停止收集，流式增量不再白刷。
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)

    // 界面基类与 lifecycleScope：debug 诊断页仍用 Views + lifecycleScope，所以 activity-ktx 还得留着。
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    // 依赖注入：进程级单例（本机 ipc 持有者、HTTP 客户端）统一由 di/AppModule.kt 提供。
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // 数据面（HTTP /api/v1）与协议解析。目前由 debug 自检真实使用，data/ 层落地后接管。
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    // 聊天正文渲染：commonmark 解析 Markdown，HaliLib 提供 RichTextString/列表/表格这些排版原语。
    // AST 遍历与块布局是自己写的（render/），不直接用 HaliLib 的整套渲染器。
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.commonmark.ext.task.list.items)
    implementation(libs.hali.richtext.ui)
    implementation(libs.hali.richtext.ui.material3)
    // 代码块语法高亮（第 3 步）：Prism4j 分支自带语法与 GrammarLocator，见 version catalog。
    implementation(libs.prism4j)
    // 数学公式（第 4 步）：JLaTeXMath 原生排版，字体随 AAR 打包，不引 WebView/KaTeX。
    implementation(libs.jlatexmath)

    // JVM 单测只跑纯逻辑（档案序列化、SSE 解析这类），不碰 Android 框架，也不需要设备。
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.kotlin.test.junit)
}
