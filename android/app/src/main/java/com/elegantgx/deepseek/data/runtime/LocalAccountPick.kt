package com.elegantgx.deepseek.data.runtime

import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ServerProfile

/**
 * 本机档案里「上次用的那个账号」。
 *
 * 先信 `lastUsedAccountId`（用户最后一次真正连上的）；指到一个不存在的账号时（账号被删、
 * 档案被手工改过）再退回 `lastUsedAt` 最大的那个。**不看有没有凭据**：凭据只是「能不能免密」，
 * 不是「上次用的是谁」——这一点和冷启动选服务器是同一条判据。
 */
internal fun ServerProfile.lastUsedAccount(): Account? =
    lastUsedAccountId?.let { id -> accounts.firstOrNull { it.id == id } }
        ?: accounts.maxByOrNull { it.lastUsedAt }
