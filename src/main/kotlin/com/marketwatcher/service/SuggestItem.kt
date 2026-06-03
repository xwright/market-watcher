package com.marketwatcher.service

/**
 * 东财搜索 API 返回的条目
 */
data class SuggestItem(
    val code: String,       // 纯代码，如 600519、AAPL、110022
    val symbol: String,     // 带前缀代码，如 sh600519、AAPL、110022（可直接存入 settings）
    val name: String,       // 名称，如 贵州茅台、苹果、易方达消费精选
    val typeName: String    // 类型中文名，如 沪A、深A、港股、美股、基金、指数
)
