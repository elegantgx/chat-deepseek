package com.elegantgx.deepseek.di

import android.content.Context
import com.elegantgx.deepseek.data.crypto.KeystoreSecretBox
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.profile.ProfileStore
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

/**
 * 进程级单例的提供者。
 *
 * 这里只放「必须跟 App 进程同生共死」的东西：Activity 重建、`am start` 再来一次都不能多建一份。
 * 界面自己 new 出来的东西不要往这里塞。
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
}
