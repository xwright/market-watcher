package com.marketwatcher.service

/**
 * 资产类别。录入时由用户在下拉框选定，永久固化进数据结构，
 * 后续抓取 / 估值 / 展示全部按类别查表，不再依赖代码前缀猜测。
 */
enum class AssetCategory(val label: String) {
    A_SHARE("A股"),
    HK_STOCK("港股"),
    US_STOCK("美股"),
    FUND_ONSHORE("基金(场内)"),
    FUND_OFFSHORE("基金(场外)");

    /** 把用户输入（可能带 / 不带前缀）规范化为内部代码 */
    fun normalize(code: String): String {
        val c = code.trim()
        return when (this) {
            A_SHARE, FUND_ONSHORE -> prefixCn(c)
            HK_STOCK -> prefixHk(c)
            US_STOCK -> c.uppercase()
            FUND_OFFSHORE -> c // 场外基金使用原始 6 位代码
        }
    }

    private fun prefixCn(c: String): String {
        val lower = c.lowercase()
        if (lower.startsWith("sh") || lower.startsWith("sz")) return lower
        val digits = c.filter { it.isDigit() }
        if (digits.length != 6) return lower
        return if (digits[0] in setOf('6', '9', '5', '8')) "sh$digits" else "sz$digits"
    }

    private fun prefixHk(c: String): String {
        val lower = c.lowercase()
        if (lower.startsWith("hk")) return lower
        val digits = c.filter { it.isDigit() }.takeLast(5)
        return "hk" + digits.padStart(5, '0')
    }
}

/** 自选标的：代码 + 类别（类别在录入时固化，避免后续靠前缀猜类型） */
data class WatchItem(val code: String, val category: AssetCategory) {
    /** 规范化后的内部代码，如 sh600519 / hk00700 / AAPL / 110022 */
    val symbol: String get() = category.normalize(code)

    companion object {
        /**
         * 从持久化字符串解析；格式为「CATEGORY:CODE」。
         * 任何非法 / 未知类别 / 旧版格式均返回 null，由调用方安全跳过——
         * 避免早期版本（WatchItem 构造签名不同）写下的旧配置导致整个
         * MarketWatcherSettings 反序列化崩溃（曾导致 PhpStorm 下插件加载即废、无法抓行情）。
         */
        fun parseStored(s: String?): WatchItem? {
            if (s.isNullOrBlank()) return null
            val idx = s.indexOf(':')
            if (idx <= 0 || idx >= s.length - 1) return null
            val cat = runCatching { AssetCategory.valueOf(s.substring(0, idx)) }.getOrNull() ?: return null
            return WatchItem(s.substring(idx + 1), cat)
        }
    }
}
