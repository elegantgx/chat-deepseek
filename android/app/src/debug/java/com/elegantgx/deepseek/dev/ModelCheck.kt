package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.PersistentCookieJar
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.auth.StoredCookies
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.model.Versions
import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.ipc.LocalServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 消息模型的真机检查：证明类型化视图改过的会话**能被服务端原样收下并原样吐回来**，
 * 包括 Android 还没建模的键（会话级、消息级、附件级、块级各留一个）。
 *
 * 只有真服务端能回答「整包 JSON 往返是否一字不差」；MockWebServer 只能证明请求体长什么样。
 *
 * 合成会话只在本机建、验完即删：只有它能在会话/消息/附件/块四层各塞一个未知键，证明类型化层
 * 不会把它们写丢。真实数据另外核对——读一条你在 Web 端正常聊出来的会话（含重新生成的版本），
 * 只做解析与原样写回，不往账号里加任何编造内容。
 */
internal object ModelCheck {

    private const val PROFILE = "local"
    private const val ACCOUNT = "owner"
    private const val TITLE = "自检会话-消息模型"

    fun run(
        filesDir: File,
        local: LocalServer,
        http: OkHttpClient,
        secretBox: SecretBox,
        log: (String) -> Unit,
    ) {
        try {
            val dir = File(filesDir, "selfcheck")
            val profiles = ProfileStore(File(dir, ProfileStore.FILE_NAME))
            val credentials = CredentialStore(profiles, secretBox)
            val json = Json

            runBlocking {
                val target = LocalTargetResolver(local).resolve()
                if (target == null) {
                    log("I 跳过：服务没在跑")
                    return@runBlocking
                }
                if (credentials.load(PROFILE, ACCOUNT) == null) {
                    log("I 跳过：没有登录态（先跑出 D1）")
                    return@runBlocking
                }
                val api = SessionManager(http, profiles, credentials).client(target, PROFILE, ACCOUNT)
                val repo = ChatRepository(api)

                // 历史上本机会留下同名会话，先清掉，避免每跑一次多一条。
                repo.list().filter { it.title == TITLE }.forEach { stale ->
                    runCatching { repo.delete(stale.id) }
                }

                val now = System.currentTimeMillis()
                val id = "model-" + UUID.randomUUID().toString()
                val raw = json.parseToJsonElement(fixture(id, now)).jsonObject
                val session = ChatSession.from(raw)
                require(session.root == Ref.Id("m-u")) { "解析出的根不是 m-u：${session.root}" }

                val firstUser = session.messages.first()
                // 类型化地追加一条分支：旧回答 a1 必须仍在，新分支被选中。
                val branched = session.appendBranch(
                    firstUser.id,
                    listOf(
                        Message.user(id = "m-u2", content = "追加分支", createdAt = now + 10),
                        Message.assistant(
                            id = "m-a2",
                            createdAt = now + 20,
                            model = "deepseek-flash",
                            thinking = false,
                            search = false,
                            status = ReplyStatus.PENDING,
                        ),
                    ),
                )
                // 追加完再切回原回答：Web 端打开时看到的是内容完整的那条（思考、引用、来源卡），
                // 版本切换器里能切到刚追加的空分支。
                val selected = branched.selectVersion("m-a1")
                require(selected.visibleMessages.map { it.id } == listOf("m-u", "m-a1")) {
                    "切回原回答失败：${selected.visibleMessages.map { it.id }}"
                }
                val created = repo.create(selected.doc)
                log("I1 建会话 201 version=$created id=$id 标题=$TITLE")

                val loaded = repo.get(id) ?: error("刚建的会话读不回来")
                require(loaded.json == selected.json) { "整包往返丢字段：${loaded.json}" }

                val parsed = ChatSession.from(loaded.json)
                require(parsed.json == loaded.json) { "解析后再序列化改动了 JSON" }
                require(parsed.root == Ref.Id("m-u")) { "根节点没保留：${parsed.root}" }
                require(parsed.visibleMessages.map { it.id } == listOf("m-u", "m-a1")) {
                    "可见路径不对：${parsed.visibleMessages.map { it.id }}"
                }
                require(parsed.message("m-u")?.selectedChildId == "m-a1") { "原回答没有被选中" }
                require(parsed.message("m-u2") != null && parsed.message("m-a2") != null) {
                    "追加的分支丢了"
                }

                val groups = parsed.versionGroups()
                require(groups["m-a1"] == Versions(listOf("m-a1", "m-u2"), 0)) { "a1 版本组不对：${groups["m-a1"]}" }
                require(groups["m-u2"] == Versions(listOf("m-a1", "m-u2"), 1)) { "u2 版本组不对：${groups["m-u2"]}" }
                require(groups["m-a2"] == Versions(listOf("m-a2"), 0)) { "a2 版本组不对：${groups["m-a2"]}" }
                log("I2 重读一致：根/可见路径/兄弟版本都与类型化操作后一致")

                // 四处未知键都必须还在；少一处就说明类型化层把手里的 JSON 重写窄了。
                val saved = loaded.json
                require(saved["futureSessionKey"] != null) { "会话级未知键丢了" }
                val messages = saved["messages"] as JsonArray
                val savedUser = messages[0].jsonObject
                require(savedUser["futureMessageKey"] != null) { "消息级未知键丢了" }
                val files = savedUser["files"] as JsonArray
                require(files[0].jsonObject["futureAttachmentKey"] != null) { "附件级未知键丢了" }
                val savedReply = messages[1].jsonObject
                val blocks = savedReply["blocks"] as JsonArray
                require(blocks[0].jsonObject["futureBlockKey"] != null) { "块级未知键丢了" }
                require(blocks[5].jsonObject["type"]?.jsonPrimitive?.content == "future_block") {
                    "未知块类型没原样保留：${blocks[5]}"
                }
                require(savedReply["futureReplyKey"]?.jsonPrimitive?.content == "true") { "回复级未知键丢了" }
                require(savedReply["usage"] != null) { "用量丢了" }
                log("I3 未知键全部保留：会话/消息/附件/块/未知块类型")

                // 本机这份验完就删：它跑在手机里，PC 浏览器看不到；核对副本写到远端测试账号。
                repo.delete(id)
                require(repo.get(id) == null) { "本地会话没删掉" }
                log("I4 本机会话已删（合成数据不留在账号里）")
            }
            // 真实数据的核对放到最后：读你在 Web 端正常聊出来的会话，不往账号里塞任何编造内容。
            checkRealSession(http, log)
            log("消息模型检查通过")
        } catch (e: Throwable) {
            log("✗ 消息模型检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * 读一条**你在 Web 端正常聊出来的**会话做核对：类型化解析、兄弟版本分组、原样写回。
     * 不修改任何内容（连 `updatedAt` 都不动），也不往账号里加东西，所以 Web 端刷新后应毫无变化。
     * 优先挑最近更新、含助手回复的会话；刚在 Web 点过「重新生成」的那条会带着 2 个版本被读到。
     */
    private fun checkRealSession(http: OkHttpClient, log: (String) -> Unit) {
        val origin = BuildConfig.VERIFY_REMOTE_ORIGIN.trim().trimEnd('/')
        val user = BuildConfig.VERIFY_REMOTE_USER
        val password = BuildConfig.VERIFY_REMOTE_PASS
        if (origin.isEmpty() || user.isBlank() || password.isBlank()) {
            log("I5 跳过真实会话核对：没有传入 -PverifyRemoteOrigin/-PverifyRemoteUser/-PverifyRemotePass")
            return
        }
        try {
            runBlocking {
                val client = http.newBuilder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .build()
                val api = ApiClient(
                    ServerTarget.Remote(origin),
                    client,
                    PersistentCookieJar(load = { StoredCookies() }, persist = {}),
                )
                api.login(user, password)
                val repo = ChatRepository(api)

                val summaries = repo.list()
                if (summaries.isEmpty()) {
                    log("I5 跳过：账号 $user 还没有会话（先在 Web 端发一句、等回答结束，再点一次重新生成）")
                    return@runBlocking
                }

                var picked: ChatSession? = null
                for (summary in summaries.take(5)) {
                    val doc = repo.get(summary.id) ?: continue
                    val candidate = ChatSession.from(doc.json)
                    if (candidate.messages.any { it is Message.Assistant }) {
                        picked = candidate
                        break
                    }
                }
                val session = picked
                if (session == null) {
                    log("I5 跳过：最近 5 条会话里没有带助手回复的（先在 Web 端正常聊一句）")
                    return@runBlocking
                }

                val visible = session.visibleMessages
                val replies = visible.filterIsInstance<Message.Assistant>()
                require(replies.isNotEmpty()) { "可见路径上没有助手回复" }
                val blocks = replies.flatMap { it.blocks }
                val types = blocks.groupingBy { it.type }.eachCount()
                log("I5 真实会话「${session.title}」消息=${session.messages.size} 可见=${visible.size} 块类型=$types")

                val citations = blocks.filterIsInstance<Block.Text>().sumOf { it.citations.size }
                val thinking = blocks.filterIsInstance<Block.Thinking>().size
                val usage = replies.count { it.usage != null }
                log(
                    "I6 解析：思考块=$thinking 引用=$citations 有用量=$usage 状态=" +
                        replies.joinToString(",") { it.status },
                )

                // versionGroups 是「每条消息 → 它在组里的序号」，同一组会返回多条；这里一组只打一行。
                val visibleIds = visible.map { it.id }.toSet()
                val groups = session.versionGroups().values.distinctBy { it.ids }.filter { it.ids.size > 1 }
                if (groups.isEmpty()) {
                    log("I7 没有兄弟版本：若刚在 Web 点过「重新生成」，这里应该看到 2 个（其余情况正常）")
                } else {
                    groups.forEach { group ->
                        val chosen = group.ids.indexOfFirst { it in visibleIds }
                        val state = if (chosen >= 0) "当前选中第 ${chosen + 1} 个" else "不在当前路径上"
                        log("I7 版本组共 ${group.ids.size} 个版本，$state（Web 上就是 1/${group.ids.size} 那个开关）")
                    }
                }

                // 原样写回：类型化层只要偷偷丢/补一个键，这里逐键比对就会失败。
                repo.save(session.doc)
                val reloaded = repo.get(session.id) ?: error("写回后会话读不回来")
                require(reloaded.json == session.json) { "原样写回后 JSON 变了" }
                log("I8 原样写回 200，重读逐键一致（内容零改动，Web 端刷新无变化）")
            }
        } catch (e: Throwable) {
            log("✗ 真实会话核对失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** 一份「Web 端会写出来」的会话，外加四处 Android 不认识的键。 */
    private fun fixture(id: String, now: Long): String = """
        {
          "id": "$id",
          "title": "$TITLE",
          "createdAt": $now,
          "updatedAt": ${now + 1},
          "rootMessageId": "m-u",
          "futureSessionKey": { "opaque": true },
          "messages": [
            {
              "id": "m-u",
              "role": "user",
              "content": "消息模型往返测试",
              "files": [
                {
                  "id": "m-file",
                  "serverId": null,
                  "name": "note.txt",
                  "size": 12,
                  "isImage": false,
                  "mimeType": "text/plain",
                  "futureAttachmentKey": "keep"
                }
              ],
              "createdAt": $now,
              "parentId": null,
              "selectedChildId": "m-a1",
              "futureMessageKey": "keep"
            },
            {
              "id": "m-a1",
              "role": "assistant",
              "createdAt": ${now + 1},
              "model": "deepseek-flash",
              "thinking": true,
              "search": true,
              "prefix": true,
              "status": "done",
              "stopReason": "end_turn",
              "parentId": "m-u",
              "futureReplyKey": true,
              "blocks": [
                {
                  "type": "thinking",
                  "thinking": "先想一想",
                  "signature": "sig",
                  "startedAt": ${now + 2},
                  "endedAt": ${now + 900},
                  "futureBlockKey": "keep"
                },
                {
                  "type": "text",
                  "text": "总结：可用。",
                  "citations": [
                    {
                      "type": "web_search_result_location",
                      "url": "https://example.com/a",
                      "title": null,
                      "cited_text": "引文",
                      "encrypted_index": ""
                    }
                  ]
                },
                {
                  "type": "server_tool_use",
                  "id": "srvtoolu_rl_1_selfcheck",
                  "name": "deepseek_read_url",
                  "input": { "action": "read_link", "url": "https://example.com/a" },
                  "caller": { "type": "direct" },
                  "kind": "read_link"
                },
                {
                  "type": "web_search_tool_result",
                  "tool_use_id": "srvtoolu_s_1_selfcheck",
                  "kind": "search",
                  "content": [
                    {
                      "type": "web_search_result",
                      "title": "示例站点",
                      "url": "https://example.com",
                      "snippet": "自检用的搜索结果",
                      "site_icon": null,
                      "site_name": "Example",
                      "encrypted_content": "enc",
                      "page_age": null
                    }
                  ]
                },
                {
                  "type": "web_fetch_tool_result",
                  "tool_use_id": "srvtoolu_rl_1_selfcheck",
                  "kind": "read_link",
                  "signature": "sig",
                  "content": {
                    "type": "web_fetch_result",
                    "url": "https://example.com/a",
                    "content": {
                      "type": "document",
                      "source": { "type": "text", "media_type": "text/plain", "data": "页面" },
                      "title": "示例页面"
                    },
                    "published_at": "2026-01-01"
                  }
                },
                { "type": "future_block", "payload": { "x": 1 } }
              ],
              "usage": {
                "input_tokens": 10,
                "cache_creation_input_tokens": 0,
                "cache_read_input_tokens": 5,
                "output_tokens": 20,
                "server_tool_use": { "web_search_requests": 1, "tool_search": 0 }
              }
            }
          ]
        }
    """.trimIndent()
}
