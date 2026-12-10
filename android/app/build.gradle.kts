plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // KSP 是 Hilt 的注解处理器入口；它必须排在 hilt 之前。
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
}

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

// ---------------------------------------------------------------------------
// 调试签名
//
// 默认的 `~/.android/debug.keystore` 在只读 home / 沙箱里会让构建直接失败，而且它属于
// 用户环境、不属于仓库。这里改到项目根的 `.android/debug.keystore`（已 gitignore），
// 首次构建时自动生成一把标准 debug 密钥，之后一直复用同一把，debug 升级安装不会因为
// 换了密钥而失败。
//
// validateSigningDebug 会读这个文件，所以 preBuild 与它都依赖生成任务，保证顺序。
// ---------------------------------------------------------------------------
val debugKeystore = repoRoot.resolve(".android/debug.keystore")
val createDebugKeystore = tasks.register("createDebugKeystore") {
    description = "确保项目内存在 debug 签名 keystore"
    group = "build"
    outputs.file(debugKeystore)
    doLast {
        if (debugKeystore.isFile) {
            return@doLast
        }
        debugKeystore.parentFile.mkdirs()
        val keytool = File(System.getProperty("java.home"), "bin/keytool")
            .takeIf { it.canExecute() }?.absolutePath ?: "keytool"
        providers.exec {
            commandLine(
                keytool, "-genkeypair",
                "-keystore", debugKeystore.absolutePath,
                "-storetype", "PKCS12",
                "-storepass", "android",
                "-alias", "androiddebugkey",
                "-keypass", "android",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-validity", "10000",
                "-dname", "CN=Android Debug,O=Android,C=US",
            )
        }.result.get()
    }
}
tasks.named("preBuild") { dependsOn(createDebugKeystore) }
tasks.matching { it.name == "validateSigningDebug" }.configureEach { dependsOn(createDebugKeystore) }

// ---------------------------------------------------------------------------
// 发布版本与签名
//
// versionName 与 Go 二进制同源，都取仓库根的 package.json；versionCode 在文档公式
// `major*10000 + minor*100 + patch` 的基础上乘 100，再加 `-officialA.B.C` 的 patch 号：
// `0.1.6-official0.1.4` -> (106)*100+4 = 10604。
// 跟进上游时即使自己的代码没改，official patch（或我们的版本号）也会变，升级不会被
// Android 判成降级。上游 patch 超过 99 时构建失败，提醒换公式。
//
// 签名只从环境变量读：CI 在 Releases 环境注入；本地缺变量时出 unsigned 包，由 CI 的
// apksigner 校验兜底，避免误发未签名包。
// ---------------------------------------------------------------------------
val packageJson = repoRoot.resolve("package.json")
val releaseVersion: String = run {
    val pkg = groovy.json.JsonSlurper().parse(packageJson) as Map<*, *>
    pkg["version"] as? String ?: error("package.json 缺少 version：$packageJson")
}
val releaseVersionMatch = Regex("""^(\d+)\.(\d+)\.(\d+)-official\d+\.\d+\.(\d+)$""")
    .matchEntire(releaseVersion)
    ?: error("package.json 的 version 必须形如 X.Y.Z-officialA.B.C：$releaseVersion")
val (major, minor, patch, officialPatch) = releaseVersionMatch.destructured
val officialPatchNumber = officialPatch.toInt()
check(officialPatchNumber < 100) { "上游 patch 号必须小于 100：$releaseVersion" }
val computedVersionCode = (major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()) * 100 +
    officialPatchNumber

val signingEnv = listOf(
    "ANDROID_KEYSTORE_PATH",
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_ALIAS",
    "ANDROID_KEY_PASSWORD",
)
val providedSigningEnv = signingEnv.filter { providers.environmentVariable(it).isPresent }
val releaseStoreType = providers.environmentVariable("ANDROID_KEYSTORE_TYPE").orNull
    ?.takeIf { it.isNotBlank() } ?: "PKCS12"

android {
    namespace = "com.elegantgx.deepseek"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.elegantgx.deepseek"
        minSdk = 26
        targetSdk = 35
        versionCode = computedVersionCode
        versionName = releaseVersion
        // 只出 arm64；Go 后端和 WebView 都不需要 32 位。
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    signingConfigs {
        // 调试签名也放项目内：密钥不依赖 ~/.android，clean/新机器上也能直接出 debug APK。
        getByName("debug") {
            storeFile = debugKeystore
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (providedSigningEnv.size == signingEnv.size) {
            create("release") {
                storeFile = file(providers.environmentVariable("ANDROID_KEYSTORE_PATH").get())
                storeType = releaseStoreType
                storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").get()
            }
        } else if (providedSigningEnv.isNotEmpty()) {
            error(
                "release 签名环境变量不完整：已有 ${providedSigningEnv.joinToString()}，" +
                    "还需要 ${signingEnv - providedSigningEnv.toSet()}",
            )
        }
    }

    buildTypes {
        release {
            // R8：删无用代码 + 混淆 + 资源裁剪。WebView 的 @JavascriptInterface 和
            // JLaTeXMath 的反射点见 proguard-rules.pro。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            // 纯 JVM 单测里没有 Android 框架；Log 这类调用返回默认值即可。
            // 否则异常兜底路径里的一句 Log.w 会在测试里抛「not mocked」，
            // 把「命令失败必须有下文」这条不变量本身打断。
            isReturnDefaultValues = true
        }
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

    // 界面基类（ComponentActivity）来自 activity-compose；它的 lifecycleScope 等扩展
    // 也随 activity-ktx 传递进来，不需要单独声明。
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    // 依赖注入：进程级单例（本机 ipc 持有者、HTTP 客户端）统一由 di/AppModule.kt 提供。
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // 数据面（HTTP /api/v1）与协议解析：会话、流式、附件、设置都走这里。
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
