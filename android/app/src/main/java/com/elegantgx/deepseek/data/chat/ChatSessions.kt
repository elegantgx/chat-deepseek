package com.elegantgx.deepseek.data.chat

/**
 * 状态层需要的会话存储动作；[ChatRepository] 是唯一的生产实现。
 *
 * 单独抽接口只为让状态层能对着假实现测竞态（保存挂起、删除失败、读取期间改名这些时序），
 * 业务规则不要写进实现里：版本锁与「409 不静默覆盖」仍归 [ChatRepository]，
 * 缓存、未保存标记、删除期间的写回拦截属于状态层。
 */
interface ChatSessions {

    suspend fun list(): List<ChatSummary>

    suspend fun get(id: String): SessionDoc?

    suspend fun save(doc: SessionDoc): Long

    suspend fun rename(id: String, title: String, now: Long): Boolean

    suspend fun delete(id: String)

    /**
     * 用一个事务替换当前账号的全部会话（`POST /api/v1/import`）。请求体流式写出，
     * 几百 MiB 的归档不在内存里拼字符串。成功后本地版本按 [ImportSessionsPayload.sessionIds]
     * 重置为 1；会话为空时不会走到这里——空归档是「清空」而不是「导入空列表」，服务端也拒绝空数组。
     */
    suspend fun importAll(payload: ImportSessionsPayload)

    /** 删除一个附件；导入失败时清理刚上传的文件。 */
    suspend fun deleteFile(id: String)

    /** 清空当前账号的全部附件；只在清空全部历史时用。 */
    suspend fun deleteAllFiles()

    /** 读附件原件；服务端没有（404）返回 null，导出时该图片只写元数据。 */
    suspend fun downloadFile(id: String): ByteArray?
}
