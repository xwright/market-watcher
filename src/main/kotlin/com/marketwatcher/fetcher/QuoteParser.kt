package com.marketwatcher.fetcher

import com.marketwatcher.service.QuoteData

/**
 * 行情抓取策略接口
 * 每个实现类负责一类数据源（新浪/东财/Yahoo）
 */
interface QuoteParser {
    /** 是否支持该 symbol */
    fun supports(symbol: String): Boolean

    /** 构建请求 URL */
    fun buildUrl(symbol: String): String

    /** 解析响应体，失败返回带 failed=true 的 QuoteData */
    fun parse(symbol: String, body: String): QuoteData
}
