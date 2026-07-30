package com.marketwatcher.fetcher

import com.marketwatcher.service.QuoteData

/**
 * 腾讯财经行情接口（qt.gtimg.cn）：覆盖 A股（sh/sz）、港股（hk）、场内 ETF。
 *
 * 作为新浪的兜底数据源：
 *  - 无需 Referer / 特殊 UA，比新浪更抗反爬，新浪被政策关闭时仍可出实时价；
 *  - 响应格式（纯文本，一行一个，~ 分隔）：
 *      v_sh600519="1~贵州茅台~600519~现价~昨收~今开~..."
 *    现价固定在 index 3、昨收在 index 4，涨跌幅由此推算；
 *  - 支持批量：q=sh600519,sz000333,sh563020 一次返回多只。
 *
 * 注意：腾讯不提供场外基金盘中估值（jj_ 仅给官方净值），场外基金兜底改用
 * 东财持仓 + 腾讯个股价本地估算（见 QuoteService.estimateFallback）。
 */
class TencentParser : QuoteParser {

    companion object {
        private val BATCH_RE = Regex("""v_(\w+)="([^"]*)";""")
    }

    override fun supports(symbol: String): Boolean {
        val s = symbol.lowercase()
        return s.startsWith("sh") || s.startsWith("sz") || s.startsWith("hk")
    }

    override fun buildUrl(symbol: String): String =
        "https://qt.gtimg.cn/q=${symbol.lowercase()}"

    override fun parse(symbol: String, body: String): QuoteData = parseContent(symbol, body)

    /** 批量解析（一次请求多只，每行 `v_XXX="..."`） */
    fun parseBatchBody(body: String): Map<String, QuoteData> {
        val result = mutableMapOf<String, QuoteData>()
        for (m in BATCH_RE.findAll(body)) {
            val sym = m.groupValues[1]
            val content = m.groupValues[2]
            result[sym] = if (content.isBlank()) failed(sym, "无数据") else parseContent(sym, content)
        }
        return result
    }

    private fun parseContent(symbol: String, body: String): QuoteData {
        return try {
            val start = body.indexOf('"')
            val end = body.lastIndexOf('"')
            if (start == -1 || end <= start) return failed(symbol, "响应为空")
            val content = body.substring(start + 1, end)
            if (content.isBlank()) return failed(symbol, "无数据（代码可能有误）")
            val f = content.split("~")
            if (f.size < 5) return failed(symbol, "字段不足")
            val name = f[1].ifBlank { symbol }
            val rawPrice = f[3].toDoubleOrNull() ?: return failed(symbol, "现价解析失败")
            val prevClose = f[4].toDoubleOrNull() ?: return failed(symbol, "昨收解析失败")
            // 与新浪源一致：个别情况下腾讯可能把现价返回 0（停牌 / 接口异常 / 部分非交易时段），
            // 直接据此算涨跌幅会得到 -100% 的明显错误。回退用昨收作基准、涨跌幅归零（港股现已
            // 改腾讯主源，必须与新浪防御对齐，否则重现 -100% 类 bug）。
            val price = if (rawPrice == 0.0 && prevClose != 0.0) prevClose else rawPrice
            val change = price - prevClose
            val changePct = if (prevClose != 0.0) change / prevClose * 100 else 0.0
            QuoteData(symbol, name, price, change, changePct)
        } catch (e: Exception) {
            failed(symbol, e.message ?: "解析错误")
        }
    }

    private fun failed(symbol: String, reason: String) =
        QuoteData(symbol, symbol, 0.0, 0.0, 0.0, failed = true, failReason = reason)
}
