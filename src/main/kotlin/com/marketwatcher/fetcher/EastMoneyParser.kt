package com.marketwatcher.fetcher

import com.google.gson.JsonParser
import com.marketwatcher.service.QuoteData

/**
 * 东方财富天天基金接口：覆盖公募基金（6位数字，首位0/1/5/6）
 *
 * 接口：http://fundgz.1234567.com.cn/js/{code}.js
 * 响应：jsonpgz({"fundcode":"110022","name":"易方达消费行业股票","jzrq":"2024-01-02","dwjz":"2.1234","gsz":"2.1300","gszzl":"0.31",...})
 *   gsz = 估算净值（盘中实时估算）
 *   gszzl = 估算涨跌幅%
 *   dwjz = 上一日净值
 */
class EastMoneyParser : QuoteParser {

    // 6位纯数字基金代码，首位 0/1/5/6
    private val fundRegex = Regex("""^[0156]\d{5}$""")

    override fun supports(symbol: String): Boolean = fundRegex.matches(symbol)

    override fun buildUrl(symbol: String): String {
        val ts = System.currentTimeMillis()
        return "http://fundgz.1234567.com.cn/js/$symbol.js?rt=$ts"
    }

    override fun parse(symbol: String, body: String): QuoteData {
        return try {
            // 去掉 jsonpgz(...) 包装
            val jsonStart = body.indexOf('(')
            val jsonEnd = body.lastIndexOf(')')
            if (jsonStart == -1 || jsonEnd <= jsonStart) return failed(symbol, "响应格式错误")
            val json = body.substring(jsonStart + 1, jsonEnd)
            val obj = JsonParser.parseString(json).asJsonObject

            val name = obj.get("name")?.asString ?: symbol
            // 优先用估算净值（盘中），否则用昨日净值
            val gsz = obj.get("gsz")?.asString?.toDoubleOrNull()
            val dwjz = obj.get("dwjz")?.asString?.toDoubleOrNull() ?: 0.0
            val price = gsz ?: dwjz
            val changePct = obj.get("gszzl")?.asString?.toDoubleOrNull() ?: 0.0
            val change = if (gsz != null) gsz - dwjz else dwjz * changePct / 100.0

            QuoteData(symbol, name, price, change, changePct)
        } catch (e: Exception) {
            failed(symbol, e.message ?: "基金数据解析失败")
        }
    }

    private fun failed(symbol: String, reason: String) =
        QuoteData(symbol, symbol, 0.0, 0.0, 0.0, failed = true, failReason = reason)
}
