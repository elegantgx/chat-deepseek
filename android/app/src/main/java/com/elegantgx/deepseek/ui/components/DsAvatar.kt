package com.elegantgx.deepseek.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 服务端头像（data URL）→ [ImageBitmap]，解码在 IO 上；空串或解不出来返回 null。
 * 27 账号页与 12 抽屉账户行显示同一张头像，所以解码只留这一份；键是 data URL 本身。
 */
@Composable
fun rememberAvatarBitmap(dataUrl: String): ImageBitmap? {
    val image by produceState<ImageBitmap?>(initialValue = null, dataUrl) {
        value = if (dataUrl.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) { decodeAvatarDataUrl(dataUrl)?.asImageBitmap() }
        }
    }
    return image
}

private fun decodeAvatarDataUrl(dataUrl: String): Bitmap? = runCatching {
    val marker = ";base64,"
    val index = dataUrl.indexOf(marker)
    if (index <= 0) {
        return@runCatching null
    }
    val payload = dataUrl.substring(index + marker.length)
    if (payload.isEmpty()) {
        return@runCatching null
    }
    val bytes = Base64.decode(payload, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()
