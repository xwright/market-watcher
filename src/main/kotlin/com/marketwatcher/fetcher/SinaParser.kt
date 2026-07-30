package com.marketwatcher.fetcher

import com.marketwatcher.service.QuoteData

/**
 * 新浪财经接口：覆盖 A股（sh/sz）、港股（hk）、场内 ETF（sh/sz）
 *
 * 响应格式（纯文本，一行一个）：
 *   var hq_str_sh600519="贵州茅台,1488.00,1490.00,1500.00,1510.00,1480.00,...";
 *   字段顺序（A股）：
 *     0=名称, 1=今开, 2=昨收, 3=现价, 4=最高, 5=最低, 31=涨跌额, ...
 *   港股格式：0=英文名, 1=中文名, 2=今开, 3=昨收, 4=最高, 5=最低, 6=现价, 7=涨跌额, 8=涨跌幅%
 *   （曾误用 f[5] 当现价、f[2] 当昨收，导致港股行情错得离谱，已修正为 f[6]/f[3]）
 *
 *   ⚠️ 非交易时段陷阱（A股/港股通用）：新浪在未开盘、集合竞价前、停牌期间会把
 *   「现价」字段返回 0.000（A股= f[3]，港股= f[6]）。若直接据此计算涨跌幅会得到
 *   -100% 的明显错误。故解析时对「现价==0」回退用昨收作基准、涨跌幅归零，与行情
 *   软件「未开盘显示昨收」的惯例一致（腾讯兜底源未开盘也返回真实最新价，不受此影响）。
 */
class SinaParser : QuoteParser {

    companion object {
        private val BATCH_RE = Regex("""var hq_str_(\w+)="([^"]*)";""")
    }

    override fun supports(symbol: String): Boolean {
        val s = symbol.lowercase()
        return s.startsWith("sh") || s.startsWith("sz") || s.startsWith("hk")
    }

    override fun buildUrl(symbol: String): String {
        val s = symbol.lowercase()
        return "https://hq.sinajs.cn/list=$s"
    }

    override fun parse(symbol: String, body: String): QuoteData {
        return try {
            val start = body.indexOf('"')
            val end = body.lastIndexOf('"')
            if (start == -1 || end <= start) return failed(symbol, "响应为空")
            val content = body.substring(start + 1, end)
            if (content.isBlank()) return failed(symbol, "无数据（代码可能有误）")
            parseContent(symbol, content)
        } catch (e: Exception) {
            failed(symbol, e.message ?: "解析错误")
        }
    }

    /** 解析单只标的的引号内数据段 */
    private fun parseContent(symbol: String, content: String): QuoteData {
        val fields = content.split(",")
        val s = symbol.lowercase()
        return if (s.startsWith("hk")) parseHk(symbol, fields) else parseAShare(symbol, fields)
    }

    /**
     * 批量解析响应体（一次请求多只，每行 `var hq_str_XXX="...";`）
     * 返回 symbol -> QuoteData
     */
    fun parseBatchBody(body: String): Map<String, QuoteData> {
        val result = mutableMapOf<String, QuoteData>()
        for (m in BATCH_RE.findAll(body)) {
            val sym = m.groupValues[1]
            val content = m.groupValues[2]
            result[sym] = if (content.isBlank()) failed(sym, "无数据") else parseContent(sym, content)
        }
        return result
    }

    /**
     * 批量解析场外基金当天估值（新浪 fu_ 格式）。
     * 响应形如 `var hq_str_fu_110022="...";`，逐条复用 parseOffshore 解析，
     * 返回以去前缀后的 6 位代码（110022）为 key 的 Map，便于与 WatchItem.symbol 对齐。
     */
    fun parseOffshoreBatch(body: String): Map<String, QuoteData> {
        val result = mutableMapOf<String, QuoteData>()
        for (m in BATCH_RE.findAll(body)) {
            val sym = m.groupValues[1]          // fu_110022
            val content = m.groupValues[2]
            val code = sym.removePrefix("fu_")   // 110022
            result[code] = if (content.isBlank()) failed(code, "无数据") else parseOffshore(code, content)
        }
        return result
    }

    private fun parseAShare(symbol: String, f: List<String>): QuoteData {
        if (f.size < 32) return failed(symbol, "字段不足")
        val name = f[0].ifBlank { symbol }
        val prevClose = f[2].toDoubleOrNull() ?: return failed(symbol, "昨收解析失败")
        val rawPrice = f[3].toDoubleOrNull() ?: return failed(symbol, "现价解析失败")
        // 新浪在未开盘/集合竞价前/停牌期间会把 f[3]（现价）返回 0.000，据此算涨跌幅会得到
        // -100% 的明显错误。回退用昨收作为现价基准、涨跌幅归零（未开盘显示昨收的惯例）。
        val price = if (rawPrice == 0.0) prevClose else rawPrice
        val change = price - prevClose
        val changePct = if (prevClose != 0.0) change / prevClose * 100 else 0.0
        return QuoteData(symbol, name, price, change, changePct)
    }

    private fun parseHk(symbol: String, f: List<String>): QuoteData {
        if (f.size < 9) return failed(symbol, "港股字段不足")
        val name = f[1].ifBlank { f[0].ifBlank { symbol } }   // 新浪港股 [0]=英文名 [1]=中文名
        val prevClose = f[3].toDoubleOrNull() ?: return failed(symbol, "港股昨收解析失败")
        val rawPrice = f[6].toDoubleOrNull() ?: return failed(symbol, "港股现价解析失败")
        // 同 A股：未开盘时 f[6]（现价）可能为 0 或恰好等于昨收，回退昨收避免异常涨跌幅
        val price = if (rawPrice == 0.0) prevClose else rawPrice
        val change = price - prevClose
        val changePct = if (prevClose != 0.0) change / prevClose * 100 else 0.0
        return QuoteData(symbol, name, price, change, changePct)
    }

    private fun failed(symbol: String, reason: String) =
        QuoteData(symbol, symbol, 0.0, 0.0, 0.0, failed = true, failReason = reason)

    // ── 场外基金估值（新浪 fu_ 前缀）────────────────────────────

    /** 场外基金估值 URL：hq.sinajs.cn/list=fu_{code}（code 为原始 6 位） */
    fun buildOffshoreUrl(code: String): String = "https://hq.sinajs.cn/list=fu_$code"

    /**
     * 解析场外基金当天估值（新浪 fu_ 格式）。
     *
     * 注意：本方法接收的是【已抽取的正文】（引号内的字段串，不含外层引号），
     * 因为批量解析 [parseOffshoreBatch] 已经把 `var hq_str_fu_xxx="..."` 中引号内的
     * 内容提取出来再传入；不要再按整行去找引号，否则在纯正文里找不到引号会误判失败。
     *
     * 字段顺序：名称,时间,估值,单位净值,累计净值,0,估值涨跌幅,净值日期,上期净值,涨跌幅
     * 取 估值 作为现价、估值涨跌幅 作为涨跌幅，并标记 isEstimated。
     */
    fun parseOffshore(symbol: String, content: String): QuoteData {
        return try {
            if (content.isBlank()) return failed(symbol, "无数据（代码可能有误）")
            val f = content.split(",")
            if (f.size < 7) return failed(symbol, "字段不足")
            val name = f[0].ifBlank { symbol }
            val price = f[2].toDoubleOrNull() ?: return failed(symbol, "估值解析失败")
            // 优先用官方估值涨跌幅；缺失时回退 (估值-单位净值)/单位净值
            val changePct = f[6].toDoubleOrNull() ?: run {
                val nav = f[3].toDoubleOrNull()
                if (nav != null && nav != 0.0) (price - nav) / nav * 100 else 0.0
            }
            QuoteData(
                symbol, name, price,
                change = price * changePct / 100.0,
                changePct = changePct,
                isEstimated = true
            )
        } catch (e: Exception) {
            failed(symbol, e.message ?: "解析错误")
        }
    }

}
