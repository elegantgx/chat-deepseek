package com.elegantgx.deepseek.data.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 会话 JSON 的字段读写助手。
 *
 * 读：类型不对、键不存在一律返回 null，**不拿默认值冒充原文**（0、空串这些默认值只由调用方
 * 在展示时决定，写回时不会凭空多出一个键）。
 * 写：`withX` 只替换目标键，其余键（包括 Android 不认识的）连顺序都不动。
 */

internal fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.int(key: String): Int? = long(key)?.let { value ->
    if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
}

internal fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

/** 派生 JSON：只替换给定键；[value] 为 null 表示删除该键（对应 JS 里的 `undefined`）。 */
internal fun JsonObject.withValue(key: String, value: JsonElement?): JsonObject =
    if (value == null) JsonObject(this - key) else JsonObject(this + (key to value))

internal fun JsonObject.withString(key: String, value: String?): JsonObject =
    withValue(key, value?.let(::JsonPrimitive))

internal fun JsonObject.withLong(key: String, value: Long?): JsonObject =
    withValue(key, value?.let(::JsonPrimitive))

internal fun JsonObject.withBool(key: String, value: Boolean?): JsonObject =
    withValue(key, value?.let(::JsonPrimitive))
