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
    val failReason: String = "",
    /** 是否为估算值（场外基金：盘中估值，非官方实时净值） */
    val isEstimated: Boolean = false,
    /** 所属资产类别（录入时固化），用于浮窗按分类切换 */
    val category: AssetCategory? = null,
    /** 本次数据成功获取的时间戳（ms）；0 表示从未成功，用于判断数据是否陈旧 */
    val updatedAt: Long = 0L
) {
    /** 状态栏显示用短文本：茅台 +1.23% ；场外估算追加「估」标记 */
    fun toStatusText(): String {
        if (failed) return "$name --"
        val sign = if (changePct >= 0) "+" else ""
        val est = if (isEstimated) "估" else ""
        return "$name$est ${sign}%.2f%%".format(changePct)
    }

    /** 浮窗表格用文本：涨幅列 */
    fun toPctText(): String {
        if (failed) return "--"
        val sign = if (changePct >= 0) "+" else ""
        return "${sign}%.2f%%".format(changePct)
    }

    /** 现价文本（场外基金此处显示当天估值） */
    fun toPriceText(): String {
        if (failed) return "--"
        return "%.3f".format(price)
    }

    /** 估算说明（用于浮窗 tooltip）：仅提示为盘中估值，不展示净值 */
    fun estimateTooltip(): String? {
        if (!isEstimated) return null
        return "盘中估值（非官方实时净值）"
    }

    /** 数据是否陈旧：未失败、曾有成功、且距上次成功超过阈值 */
    fun isStale(thresholdMs: Long): Boolean =
        !failed && updatedAt != 0L && (System.currentTimeMillis() - updatedAt) > thresholdMs
}
