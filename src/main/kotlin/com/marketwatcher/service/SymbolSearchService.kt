package com.marketwatcher.service

import com.google.gson.JsonParser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.marketwatcher.settings.MarketWatcherSettings
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 东财智能搜索服务
 *
 * 调用 searchapi.eastmoney.com/api/suggest/get 接口，
 * 支持中文/拼音/代码搜索，覆盖 A股、港股、美股、基金、指数。
 *
 * 搜索结果会自动过滤：只保留 AStock / HK / UsStock / OTCFund / UniversalIndex / Fund，
 * 已添加的标的不会出现在候选列表中。
 */
@Service(Service.Level.APP)
class SymbolSearchService {

    private val httpClient: OkHttpClient
        get() = QuoteService.instance.httpClient

    private val listeners = CopyOnWriteArrayList<(List<SuggestItem>) -> Unit>()

    // 只保留有价值的分类（不含指数，指数可手动输入代码添加）
    private val validClassifies = setOf(
        "AStock", "HK", "UsStock", "OTCFund", "Fund"
    )

    companion object {
        private const val API_URL =
            "https://searchapi.eastmoney.com/api/suggest/get?type=11,12,13,14&token=D43BF722C8E33BDC906FB84D85E326E8&count=10"

        val instance: SymbolSearchService
            get() = ApplicationManager.getApplication().getService(SymbolSearchService::class.java)
    }

    // ── 搜索入口 ────────────────────────────────────────────────────

    /**
     * 根据关键词搜索标的，返回带前缀的 SuggestItem 列表。
     * 纯同步方法，应在后台线程调用。
     */
    fun search(keyword: String): List<SuggestItem> {
        if (keyword.isBlank()) return emptyList()

        val trimmed = keyword.trim()
        val url = "$API_URL&input=${java.net.URLEncoder.encode(trimmed, "UTF-8")}"

        return try {
            val req = Request.Builder().url(url).build()
            val resp = httpClient.newCall(req).execute()
            val body = if (!resp.isSuccessful) {
                resp.close(); null
            } else {
                resp.body?.string().also { resp.close() }
            }
            if (body == null) {
                emptyList()
            } else {
                parseResponse(body, trimmed)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ── 解析响应 ────────────────────────────────────────────────────

    private fun parseResponse(body: String, keyword: String): List<SuggestItem> {
        val root = try {
            JsonParser.parseString(body).asJsonObject
        } catch (_: Exception) {
            return emptyList()
        }

        val data = root.getAsJsonObject("QuotationCodeTable")?.getAsJsonArray("Data")
        if (data == null || data.size() == 0) return emptyList()

        val addedSymbols = MarketWatcherSettings.instance.state.symbols.map { it.lowercase() }.toSet()

        return data.mapNotNull { elem ->
            val obj = elem.asJsonObject
            val code = obj.get("Code")?.asString ?: return@mapNotNull null
            val name = obj.get("Name")?.asString ?: return@mapNotNull null
            val classify = obj.get("Classify")?.asString ?: return@mapNotNull null
            val typeName = obj.get("SecurityTypeName")?.asString ?: return@mapNotNull null
            val mktNum = obj.get("MktNum")?.asString ?: return@mapNotNull null

            if (classify !in validClassifies) return@mapNotNull null

            val symbol = toPrefixedCode(code, classify, mktNum)

            if (symbol.lowercase() in addedSymbols) return@mapNotNull null

            SuggestItem(code, symbol, name, typeName)
        }
    }

    /**
     * 将搜索结果转换为插件内部使用的带前缀代码格式：
     * - A股沪市（JYS=1）→ sh600519
     * - A股深市（JYS=0）→ sz000001
     * - 港股（MktNum=116）→ hk00700
     * - 美股（MktNum=105）→ AAPL
     * - 基金（Classify=OTCFund/Fund，6位数字）→ 110022
     */
    private fun toPrefixedCode(code: String, classify: String, mktNum: String): String {
        return when (classify) {
            "AStock" -> {
                val prefix = when (mktNum) {
                    "1" -> "sh"   // 沪市
                    "0" -> "sz"   // 深市
                    else -> "sh"  // 默认沪市
                }
                "$prefix$code"
            }
            "HK" -> "hk$code"
            "UsStock" -> code.uppercase()    // AAPL, MSFT
            "OTCFund", "Fund" -> code        // 基金直接用6位代码
            else -> code
        }
    }

    // ── Listener（预留，供 UI 异步搜索时使用） ───────────────────────

    fun addListener(listener: (List<SuggestItem>) -> Unit) = listeners.add(listener)
    fun removeListener(listener: (List<SuggestItem>) -> Unit) = listeners.remove(listener)
}
