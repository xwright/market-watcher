package com.marketwatcher.service

import com.google.gson.Gson
import com.intellij.openapi.application.PathManager
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.Proxy
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

/**
 * 场外基金持仓 / 净值缓存。
 *
 * 数据来源（均为东方财富公开接口，无需登录 / token）：
 *  - 前十大持仓 + 占净值比：FundArchivesDatas.aspx?type=jjcc
 *  - 昨日单位净值：pingzhongdata/{code}.js（Data_netWorthTrend 末条）
 *
 * 持仓每季度才变，故缓存 6 小时（内存 + 磁盘），避免每次刷新都拉 500KB。
 * 并发去重：同一基金同时刷新只抓一次。
 */
class FundHoldingCache {

    companion object {
        val instance: FundHoldingCache = FundHoldingCache()
        private val TTL_MS = 6L * 60 * 60 * 1000 // 6 小时
    }

    /** 单只基金的前十大 A 股持仓 */
    data class Holding(val symbol: String, val name: String, val weightPct: Double)

    /** 基金持仓快照 */
    data class FundHolding(
        val code: String,
        val fundName: String,
        val navYest: Double,
        val reportDate: String?,
        val holdings: List<Holding>
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .proxy(Proxy.NO_PROXY)
        .addInterceptor { chain ->
            val req = chain.request()
            chain.proceed(
                req.newBuilder()
                    // 完整浏览器 UA，避免被识别为爬虫
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                    )
                    .apply {
                        // 东财 FundArchivesDatas(jjcc) 接口必须以 fundf10 域为 Referer，
                        // 否则返回 404（被判定为非法请求），导致场外基金持仓永远取不到。
                        if (req.url.host.contains("fundf10")) {
                            header("Referer", "https://fundf10.eastmoney.com/")
                        }
                    }
                    .build()
            )
        }
        .build()

    private val gson = Gson()
    // 有界线程池（4 线程 + daemon），避免多只场外基金同时刷新时瞬间创建大量线程
    private val executor = Executors.newFixedThreadPool(4, ThreadFactory { r ->
        Thread(r, "FundHoldingCache").apply { isDaemon = true }
    })
    private val inflight = ConcurrentHashMap<String, Future<FundHolding?>>()
    private val memCache = ConcurrentHashMap<String, CacheEntry>()
    private data class CacheEntry(val holding: FundHolding, val ts: Long)

    /** 获取持仓快照：内存 → 磁盘 → 网络（带并发去重） */
    fun getHoldings(code: String): FundHolding? {
        val mem = memCache[code]
        if (mem != null && System.currentTimeMillis() - mem.ts < TTL_MS) return mem.holding

        loadDisk(code)?.let {
            memCache[code] = CacheEntry(it, System.currentTimeMillis())
            return it
        }

        inflight[code]?.let { return runCatching { it.get() }.getOrNull() }
        val future = executor.submit<FundHolding?> { fetchAndCache(code) }
        val existing = inflight.putIfAbsent(code, future)
        if (existing != null) return runCatching { existing.get() }.getOrNull()
        return try {
            future.get()
        } finally {
            inflight.remove(code, future)
        }
    }

    private fun fetchAndCache(code: String): FundHolding? {
        val h = runCatching { fetch(code) }.getOrNull() ?: return null
        memCache[code] = CacheEntry(h, System.currentTimeMillis())
        saveDisk(code, h)
        return h
    }

    private fun fetch(code: String): FundHolding? {
        val jjcc = fetchText(jjccUrl(code)) ?: return null
        val holdings = parseHoldings(jjcc)
        if (holdings.isEmpty()) return null

        val pz = fetchText(pzUrl(code))
        val navYest = parseNav(pz) ?: return null // 昨净值是估值基数，缺失则无法估算
        val fundName = parseFundName(pz) ?: code
        val reportDate = parseReportDate(jjcc)
        return FundHolding(code, fundName, navYest, reportDate, holdings)
    }

    private fun fetchText(url: String): String? {
        val req = Request.Builder().url(url).build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }

    // ── 解析：前十大 A 股持仓 + 占净值比 ───────────────────────────

    private fun parseHoldings(html: String): List<Holding> {
        val table = Regex("content:\"(.*?</table>)\"").find(html)?.groupValues?.get(1) ?: return emptyList()
        val result = mutableListOf<Holding>()
        for (row in Regex("<tr>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL).findAll(table)) {
            val r = row.groupValues[1]
            val link = Regex("unify/r/(\\d)\\.(\\d{6})").find(r) ?: continue
            val market = link.groupValues[1]
            val code = link.groupValues[2]
            // 仅纳入 A 股（sh/sz）；港股 / 美股持仓暂不计收益（按既定决策仅 A 股）
            val symbol = when (market) {
                "1" -> "sh$code"
                "0" -> "sz$code"
                else -> continue
            }
            val w = Regex("(\\d+\\.\\d+)%").find(r)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val name = extractName(r, code)
            result.add(Holding(symbol, name, w))
            if (result.size >= 10) break
        }
        return result
    }

    private fun extractName(row: String, code: String): String {
        val tol = Regex("class='tol'><a[^>]*>([^<]+)</a>").find(row)?.groupValues?.get(1)
        if (tol != null && tol != code) return tol
        return Regex("<a[^>]*>([^<]+)</a>").findAll(row)
            .map { it.groupValues[1] }
            .firstOrNull { it != code } ?: code
    }

    // ── 解析：昨日净值（netWorthTrend 末条 y）──

    private fun parseNav(pz: String?): Double? {
        if (pz == null) return null
        val arr = Regex("Data_netWorthTrend\\s*=\\s*(\\[.*?\\]);", RegexOption.DOT_MATCHES_ALL)
            .find(pz)?.groupValues?.get(1) ?: return null
        return Regex("\"y\":([0-9.]+)").findAll(arr)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .lastOrNull()
    }

    private fun parseFundName(pz: String?): String? {
        if (pz == null) return null
        return Regex("fS_name\\s*=\\s*\"([^\"]*)\"").find(pz)?.groupValues?.get(1)
    }

    private fun parseReportDate(jjcc: String): String? {
        return Regex("20\\d{2}-\\d{2}-\\d{2}").find(jjcc)?.groupValues?.get(0)
    }

    // ── 磁盘缓存 ─────────────────────────────────────────────────

    private fun cacheDir(): File? = runCatching {
        val dir = File(PathManager.getSystemPath(), "market-watcher/cache")
        if (dir.exists() || dir.mkdirs()) dir else null
    }.getOrNull()

    private fun saveDisk(code: String, h: FundHolding) {
        val dir = cacheDir() ?: return
        runCatching { File(dir, "$code.json").writeText(gson.toJson(h), Charset.forName("UTF-8")) }
    }

    private fun loadDisk(code: String): FundHolding? {
        val dir = cacheDir() ?: return null
        val f = File(dir, "$code.json")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > TTL_MS) return null
        return runCatching { gson.fromJson(f.readText(Charset.forName("UTF-8")), FundHolding::class.java) }
            .getOrNull()
    }

    private fun jjccUrl(code: String) =
        "https://fundf10.eastmoney.com/FundArchivesDatas.aspx?type=jjcc&code=$code&topline=10&year=&month="

    private fun pzUrl(code: String) =
        "https://fund.eastmoney.com/pingzhongdata/$code.js"
}
