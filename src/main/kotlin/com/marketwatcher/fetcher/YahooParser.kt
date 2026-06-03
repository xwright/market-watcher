package com.marketwatcher.fetcher

import com.google.gson.JsonParser
import com.marketwatcher.service.QuoteData

/**
 * Yahoo Finance 接口：覆盖美股、美股指数（^IXIC / ^GSPC / ^DJI）
 *
 * URL: https://query1.finance.yahoo.com/v8/finance/chart/{symbol}
 * 关键字段：meta.regularMarketPrice, meta.previousClose, meta.shortName
 *
 * 注意：User-Agent 必须设置，否则 403
 */
class YahooParser : QuoteParser {

    // 纯字母、字母+数字、^开头指数
    private val usPattern = Regex("""^[\^]?[A-Za-z][A-Za-z0-9.\-]{0,9}$""")

    override fun supports(symbol: String): Boolean = usPattern.matches(symbol)

    override fun buildUrl(symbol: String): String {
        return "https://query1.finance.yahoo.com/v8/finance/chart/${symbol.uppercase()}?interval=1d&range=1d"
    }

    override fun parse(symbol: String, body: String): QuoteData {
        return try {
            val root = JsonParser.parseString(body).asJsonObject
            val meta = root
                .getAsJsonObject("chart")
                ?.getAsJsonArray("result")
                ?.get(0)?.asJsonObject
                ?.getAsJsonObject("meta")
                ?: return failed(symbol, "Yahoo 响应结构异常")

            val name = meta.get("shortName")?.asString
                ?: meta.get("symbol")?.asString
                ?: symbol
            val price = meta.get("regularMarketPrice")?.asDouble ?: return failed(symbol, "现价字段缺失")
            val prevClose = meta.get("previousClose")?.asDouble
                ?: meta.get("chartPreviousClose")?.asDouble
                ?: price
            val change = price - prevClose
            val changePct = if (prevClose != 0.0) change / prevClose * 100 else 0.0

            QuoteData(symbol, name, price, change, changePct)
        } catch (e: Exception) {
            failed(symbol, e.message ?: "Yahoo 数据解析失败")
        }
    }

    private fun failed(symbol: String, reason: String) =
        QuoteData(symbol, symbol, 0.0, 0.0, 0.0, failed = true, failReason = reason)
}
