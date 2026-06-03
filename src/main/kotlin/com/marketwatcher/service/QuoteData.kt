package com.marketwatcher.service

/**
 * 单条行情数据
 */
data class QuoteData(
    val symbol: String,
    val name: String,
    val price: Double,
    val change: Double,       // 涨跌额
    val changePct: Double,    // 涨跌幅 %
    val failed: Boolean = false,
    val failReason: String = ""
) {
    /** 状态栏显示用短文本：茅台 +1.23% */
    fun toStatusText(): String {
        if (failed) return "$name --"
        val sign = if (changePct >= 0) "+" else ""
        return "$name ${sign}%.2f%%".format(changePct)
    }

    /** 浮窗表格用文本：涨幅列 */
    fun toPctText(): String {
        if (failed) return "--"
        val sign = if (changePct >= 0) "+" else ""
        return "${sign}%.2f%%".format(changePct)
    }

    /** 现价文本 */
    fun toPriceText(): String {
        if (failed) return "--"
        return "%.3f".format(price)
    }
}
