package com.marketwatcher.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.marketwatcher.fetcher.EastMoneyParser
import com.marketwatcher.fetcher.QuoteParser
import com.marketwatcher.fetcher.SinaParser
import com.marketwatcher.fetcher.YahooParser
import com.marketwatcher.settings.MarketWatcherSettings
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 应用级服务：行情调度核心
 * - 管理定时刷新任务
 * - 提供手动刷新（会重置定时器）
 * - 结果缓存在 quotes 列表，供 UI 读取
 */
@Service(Service.Level.APP)
class QuoteService {

    // OkHttp 单例，连接池复用
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                .apply {
                    // Referer 仅对新浪接口需要（新浪会校验 Referer 拒绝无 Referer 请求）
                    if (chain.request().url.host.contains("sina")) {
                        header("Referer", "https://finance.sina.com.cn")
                    }
                }
                .build()
            chain.proceed(req)
        }
        .build()

    // 策略列表：顺序很重要，EastMoney 要在 Sina 之前（基金 6位数字首位匹配）
    private val parsers: List<QuoteParser> = listOf(
        EastMoneyParser(),
        SinaParser(),
        YahooParser()
    )

    // 行情缓存，线程安全，UI 直接读取
    val quotes: CopyOnWriteArrayList<QuoteData> = CopyOnWriteArrayList()

    // 刷新回调（UI 注册，数据更新后在 EDT 调用）
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val executor: ScheduledExecutorService = Executors.newScheduledThreadPool(2)
    private var scheduledFuture: ScheduledFuture<*>? = null

    // ── 生命周期 ────────────────────────────────────────────────────

    /** 启动定时刷新，intervalSeconds 来自 Settings */
    fun start() {
        reschedule(getIntervalSeconds())
    }

    /** 手动刷新：重置定时器（立即触发一次 fetchAll） */
    fun manualRefresh() {
        val interval = getIntervalSeconds()
        if (interval <= 0) {
            // 纯手动模式：不做定时调度，仅触发一次
            scheduledFuture?.cancel(false)
            executor.execute { fetchAll() }
        } else {
            reschedule(interval)
        }
    }

    /** 更改刷新间隔后调用，会取消旧任务、启动新任务 */
    fun reschedule(intervalSeconds: Long) {
        scheduledFuture?.cancel(false)
        if (intervalSeconds <= 0) {
            // 纯手动模式：不调度定时任务
            return
        }
        scheduledFuture = executor.scheduleWithFixedDelay(
            { fetchAll() },
            0L,
            intervalSeconds,
            TimeUnit.SECONDS
        )
    }

    fun stop() {
        scheduledFuture?.cancel(false)
        executor.shutdown()
    }

    // ── 数据抓取 ────────────────────────────────────────────────────

    /** 验证标的是否存在（供设置页面添加前校验） */
    fun validateSymbol(symbol: String): QuoteData = fetchOne(symbol.trim())

    private fun fetchAll() {
        val symbols = MarketWatcherSettings.instance.state.symbols
        if (symbols.isEmpty()) {
            quotes.clear()
            notifyListeners()
            return
        }

        val results: List<QuoteData> = symbols.mapNotNull { sym ->
            val trimmed = sym.trim()
            if (trimmed.isBlank()) null else fetchOne(trimmed)
        }

        // 按 state.symbols 顺序重建列表，保证排列顺序与设置一致
        // 优先使用新抓取的数据，fetch 失败的保留旧数据
        val resultMap = results.associateBy { it.symbol }
        val newQuotes = symbols.mapNotNull { sym ->
            resultMap[sym] ?: quotes.find { it.symbol == sym }
        }
        quotes.clear()
        quotes.addAll(newQuotes)

        // 切回 EDT 通知 UI
        notifyListeners()
    }

    private fun notifyListeners() {
        ApplicationManager.getApplication().invokeLater {
            listeners.forEach { it() }
        }
    }

    private fun fetchOne(symbol: String): QuoteData {
        val parser = parsers.firstOrNull { it.supports(symbol) }
            ?: return QuoteData(symbol, symbol, 0.0, 0.0, 0.0, true, "不支持的代码格式")

        return try {
            val url = parser.buildUrl(symbol)
            val req = Request.Builder().url(url).build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return QuoteData(symbol, symbol, 0.0, 0.0, 0.0, true, "HTTP ${resp.code}")
                resp.body?.string() ?: ""
            }
            parser.parse(symbol, body)
        } catch (e: Exception) {
            QuoteData(symbol, symbol, 0.0, 0.0, 0.0, true, e.message ?: "网络异常")
        }
    }

    // ── Listener ────────────────────────────────────────────────────

    fun addListener(listener: () -> Unit) = listeners.add(listener)
    fun removeListener(listener: () -> Unit) = listeners.remove(listener)

    private fun getIntervalSeconds(): Long =
        MarketWatcherSettings.instance.state.refreshIntervalSeconds.toLong()

    companion object {
        val instance: QuoteService
            get() = ApplicationManager.getApplication().getService(QuoteService::class.java)
    }
}
