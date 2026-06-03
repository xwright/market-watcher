package com.marketwatcher.service

/**
 * 标的类型识别工具
 * 负责：根据代码规则识别类型、生成带后缀的显示文本、从显示文本还原纯代码
 */
object SymbolType {

    enum class Type(val label: String) {
        A_STOCK("A股"),
        INDEX("指数"),
        HK_STOCK("港股"),
        US_STOCK("美股"),
        FUND("基金"),
        UNKNOWN("未知")
    }

    /** 识别代码类型 */
    fun detect(symbol: String): Type {
        val s = symbol.trim()
        return when {
            // 明确前缀判断
            s.startsWith("sh", ignoreCase = true) -> {
                val code = s.drop(2)
                if (code.startsWith("000") || code.startsWith("399") || code.startsWith("880") || code.startsWith("990"))
                    Type.INDEX else Type.A_STOCK
            }
            s.startsWith("sz", ignoreCase = true) -> {
                val code = s.drop(2)
                if (code.startsWith("399") || code.startsWith("880") || code.startsWith("990"))
                    Type.INDEX else Type.A_STOCK
            }
            s.startsWith("hk", ignoreCase = true) -> Type.HK_STOCK
            // ^开头的海外指数（^GSPC, ^DJI, ^IXIC）
            s.startsWith("^") -> Type.INDEX
            // 6位纯数字：首位 0/1/5 判断为基金（天天基金/东财格式）
            s.matches(Regex("\\d{6}")) -> {
                if (s[0] in setOf('0', '1', '5', '4', '6')) Type.FUND else Type.A_STOCK
            }
            // 纯大写字母（或含.）→ 美股
            s.matches(Regex("[A-Z.^]{1,10}")) -> Type.US_STOCK
            // 其余
            else -> Type.UNKNOWN
        }
    }

    /** 生成带后缀的显示文本，如 "sh600519 [A股]" */
    fun toDisplay(symbol: String): String {
        val type = detect(symbol)
        return if (type == Type.UNKNOWN) symbol else "$symbol [${type.label}]"
    }

    /** 从显示文本还原纯代码（去掉后缀） */
    fun fromDisplay(display: String): String {
        val idx = display.lastIndexOf(" [")
        return if (idx >= 0) display.substring(0, idx) else display
    }
}
