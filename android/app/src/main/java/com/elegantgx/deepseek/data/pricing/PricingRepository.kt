package com.elegantgx.deepseek.data.pricing

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException

/**
 * 只读价目接口。结构不合法按协议错误抛出，不能把坏文档里的错误单价显示给用户；
 * 连接层会吞掉这个失败并保持「无价目」状态（入口隐藏），不阻断聊天。
 */
class PricingRepository(private val api: ApiClient) {

    suspend fun load(): Pricing =
        Pricing.parse(api.pricing())
            ?: throw ApiException.invalidResponse("价目响应结构不合法")
}
