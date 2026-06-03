package com.marketwatcher.fetcher

import com.marketwatcher.service.QuoteData

/**
 * 新浪财经接口：覆盖 A股（sh/sz）、港股（hk）、主要指数
 *
 * 响应格式（纯文本，一行一个）：
 *   var hq_str_sh600519="贵州茅台,1488.00,1490.00,1500.00,1510.00,1480.00,...";
 *   字段顺序（A股）：
 *     0=名称, 1=今开, 2=昨收, 3=现价, 4=最高, 5=最低,
 *     31=涨跌额, ...
 *   港股格式略有不同，但现价固定在 index 6
 */
class SinaParser : QuoteParser {

    override fun supports(symbol: String): Boolean {
        val s = symbol.lowercase()
        return s.startsWith("sh") || s.startsWith("sz") || s.startsWith("hk")
    }

    override fun buildUrl(symbol: String): String {
        val s = symbol.lowercase()
        // 批量接口支持逗号分隔，这里单个调用
        return "https://hq.sinajs.cn/list=$s"
    }

    override fun parse(symbol: String, body: String): QuoteData {
        return try {
            // 找到引号内的数据段
            val start = body.indexOf('"')
            val end = body.lastIndexOf('"')
            if (start == -1 || end <= start) {
                return failed(symbol, "响应为空")
            }
            val content = body.substring(start + 1, end)
            if (content.isBlank()) {
                return failed(symbol, "无数据（代码可能有误）")
            }
            val fields = content.split(",")
            val s = symbol.lowercase()
            when {
                s.startsWith("hk") -> parseHk(symbol, fields)
                else -> parseAShare(symbol, fields)
            }
        } catch (e: Exception) {
            failed(symbol, e.message ?: "解析错误")
        }
    }

    private fun parseAShare(symbol: String, f: List<String>): QuoteData {
        if (f.size < 32) return failed(symbol, "字段不足")
        val name = f[0].ifBlank { symbol }
        val prevClose = f[2].toDoubleOrNull() ?: return failed(symbol, "昨收解析失败")
        val price = f[3].toDoubleOrNull() ?: return failed(symbol, "现价解析失败")
        val change = price - prevClose
        val changePct = if (prevClose != 0.0) change / prevClose * 100 else 0.0
        return QuoteData(symbol, name, price, change, changePct)
    }

    private fun parseHk(symbol: String, f: List<String>): QuoteData {
        // 港股字段：0=名称,1=今开,2=昨收,3=最高,4=最低,5=现价,6=涨跌额,7=涨跌幅%,...
        if (f.size < 8) return failed(symbol, "港股字段不足")
        val name = f[0].ifBlank { symbol }
        val price = f[5].toDoubleOrNull() ?: return failed(symbol, "港股现价解析失败")
        val prevClose = f[2].toDoubleOrNull() ?: return failed(symbol, "港股昨收解析失败")
        val change = price - prevClose
        val changePct = if (prevClose != 0.0) change / prevClose * 100 else 0.0
        return QuoteData(symbol, name, price, change, changePct)
    }

    private fun failed(symbol: String, reason: String) =
        QuoteData(symbol, symbol, 0.0, 0.0, 0.0, failed = true, failReason = reason)
}
