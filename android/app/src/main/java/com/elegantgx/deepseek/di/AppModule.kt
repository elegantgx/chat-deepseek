package com.elegantgx.deepseek.di

import android.content.Context
import com.elegantgx.deepseek.data.admin.AdminApi
import com.elegantgx.deepseek.data.admin.IpcAdminApi
import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.connection.ConnectionPort
import com.elegantgx.deepseek.data.crypto.KeystoreSecretBox
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.files.DirLocalFiles
import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.ipc.LocalServer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * Go 后端的数据目录（`files/data`）。
 *
 * 不是 `filesDir` 本身：同一层还放手写的诊断文件（`client.log`、`diagnostics.txt`），
 * 混在一起会被 Go 侧当成自己的东西。
 */
@Qualifier
annotation class DataDir

/** 随包发出的 Go 二进制（`libchatd.so`），位于只读的 `nativeLibraryDir`，但可执行。 */
@Qualifier
annotation class NativeBinary

/** 附件原件（对标网页端的 IndexedDB）；导入暂存用 [StagingDir]，两者不能混。 */
@Qualifier
annotation class AttachmentsDir

/** 历史导入的暂存目录：导入失败/取消只清这里，正式原件不受影响。 */
@Qualifier
annotation class StagingDir

/**
 * 手写的诊断日志（`files/client.log`）。
 *
 * 这台真机上的 logcat 不一定能读（定制系统），所以连接/登录这类「失败了但界面只显示一句话」的
 * 事必须落文件，`adb run-as … cat` 能事后查。
 */
@Qualifier
annotation class ClientLog

/**
 * 进程级单例的提供者，兼放数据层的接线。
 *
 * 带 `@Singleton` 的只放「必须跟 App 进程同生共死」的东西：Activity 重建、`am start` 再来一次都不能多建一份。
 * 不带 `@Singleton` 的几个（凭据、会话管理、本机地址解析）是无状态接线，谁 new 一份都一样，
 * 放这里只为让 `ChatRuntime` 的构造函数短一点、测试能单独换掉。界面自己 new 的东西不要往这里塞。
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    @DataDir
    fun dataDir(@ApplicationContext context: Context): File =
        File(context.filesDir, "data").apply { mkdirs() }

    @Provides
    @Singleton
    @NativeBinary
    fun nativeBinary(@ApplicationContext context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libchatd.so")

    @Provides
    @Singleton
    fun profileStore(@ApplicationContext context: Context): ProfileStore =
        ProfileStore(File(context.filesDir, ProfileStore.FILE_NAME))

    @Provides
    @Singleton
    @AttachmentsDir
    fun attachmentsLocalFiles(@ApplicationContext context: Context): LocalFiles =
        DirLocalFiles(File(context.filesDir, "files/attachments"))

    @Provides
    @Singleton
    @StagingDir
    fun stagingLocalFiles(@ApplicationContext context: Context): LocalFiles =
        DirLocalFiles(File(context.filesDir, "files/history-staging"))

    @Provides
    @Singleton
    @ClientLog
    fun clientLogFile(@ApplicationContext context: Context): File =
        File(context.filesDir, "client.log")

    /**
     * 凭据加密。密钥在 Android Keystore 里，不可导出；换机或清 Keystore 后旧密文解不开，
     * 上层据此要求重新登录（见 CredentialStore）。
     */
    @Provides
    @Singleton
    fun secretBox(): SecretBox = KeystoreSecretBox()

    /**
     * 数据面（HTTP `/api/v1`）共用的客户端。
     *
     * 这里的超时是给普通请求的。`/api/v1/stream` 是长连接，调用方要自己
     * `newBuilder().readTimeout(0, …)` 派生一个，不能改这个单例——改了别处的超时一起变。
     */
    @Provides
    @Singleton
    fun okHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // 下面三个是无状态的接线对象（不缓存数据、不持有界面），不做 @Singleton：
    // 谁要谁 new 一份和复用一份没有区别，硬绑成单例反而让测试要拆图。

    @Provides
    fun credentialStore(profiles: ProfileStore, secretBox: SecretBox): CredentialStore =
        CredentialStore(profiles, secretBox)

    /**
     * 恢复会话/探活专用：`callTimeout` 覆盖 DNS（`connectTimeout` 不覆盖）。
     *
     * 冷启动第一发请求撞上 DNS/代理挂住的真机表现是「连接失败 → 点重连一直转圈」；
     * 给整次调用封顶 8s，失败就能按预期落屏，而不是无限期地转。
     */
    @Provides
    fun sessionManager(
        http: OkHttpClient,
        profiles: ProfileStore,
        credentials: CredentialStore,
    ): SessionManager = SessionManager(
        http = http,
        profiles = profiles,
        credentials = credentials,
        bootHttp = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build(),
    )

    @Provides
    fun localTargetResolver(local: LocalServer): LocalTargetResolver = LocalTargetResolver(local)

    /** 管理面 RPC 的接口实现；抽接口是为了让 `LocalAdmin` 的参数与错误分支能在 JVM 上测。 */
    @Provides
    fun adminApi(local: LocalServer): AdminApi = IpcAdminApi(local)

    /**
     * 状态机只认这个接口。绑成 [ChatRuntime] 的同一个单例，是为了让执行器那层能在 JVM 测试里
     * 被换成 fake——真实现要摸 ipc 子进程、Keystore 与真网络，测试机上跑不起来。
     */
    @Provides
    @Singleton
    fun connectionPort(runtime: ChatRuntime): ConnectionPort = runtime
}
