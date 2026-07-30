package com.marketwatcher.service

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import kotlin.jvm.Volatile
import com.marketwatcher.fetcher.FundOffshoreParser
import com.marketwatcher.fetcher.QuoteParser
import com.marketwatcher.fetcher.SinaParser
import com.marketwatcher.fetcher.TencentParser
import com.marketwatcher.settings.MarketWatcherSettings
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 校验结果：成功携带 WatchItem，失败携带原因
 */
sealed class ValidationResult {
    data class Valid(val item: WatchItem) : ValidationResult()
    data class Invalid(val reason: String) : ValidationResult()
}

/**
 * 应用级服务：行情调度核心
 * - 管理定时刷新任务
 * - 提供手动刷新（会重置定时器）
 * - 结果缓存在 quotes 列表，供 UI 读取
 *
 * 调度方式：按 WatchItem.category 直接查表选择 Parser（录入即定型），
 * 不再依赖代码前缀猜测（旧的 supports() 顺序匹配已废弃）。
 */
@Service(Service.Level.APP)
class QuoteService : Disposable {

    // OkHttp 单例，连接池复用，新浪接口自动补 Referer
    // 注：proxy(NO_PROXY) 强制直连，绕开任何环境/IDE 代理配置差异（同一台机器 IDEA 能直连、
    // 但 PhpStorm 走了异常代理导致卡死/失败的经典差异）；callTimeout 给整个请求（含 DNS）兜底，
    // 避免个别环境下 connect/read 超时未生效而永久挂起。
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .proxy(Proxy.NO_PROXY)
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                .apply {
                    if (chain.request().url.host.contains("sina")) {
                        header("Referer", "https://finance.sina.com.cn")
                    }
                }
                .build()
            chain.proceed(req)
        }
        .build()

    private val sinaParser = SinaParser()
    private val tencentParser = TencentParser()
    private val fundOffshoreParser = FundOffshoreParser()

    // 行情缓存（原子替换，避免 clear()+addAll() 的空窗闪烁）
    private val quotesRef: AtomicReference<List<QuoteData>> = AtomicReference(emptyList())
    val quotes: List<QuoteData> get() = quotesRef.get()

    // 当前「生效」的自选列表（apply / 设置页实时添加都会更新）。
    // 浮窗分类 tab 与行情抓取均以它为准，而非直接读持久化的 state.watchItems，
    // 这样在设置页「添加」后无需点 Apply，浮窗即可立即显示新标的对应分类。
    private val liveItemsRef: AtomicReference<List<WatchItem>> = AtomicReference(emptyList())

    /** 设置当前生效的自选列表（apply 与设置页「添加」都会调用） */
    fun setItems(items: List<WatchItem>) {
        liveItemsRef.set(items)
    }

    /** 读取当前生效的自选列表（设置页打开时据此渲染，而非用持久化 state 覆盖） */
    fun liveItems(): List<WatchItem> = liveItemsRef.get()

    /**
     * 全局视图筛选：null = 全部；非 null = 仅显示该分类。
     * 作为「当前视图分类」的单一真相源，状态栏（滚动/缩略）与浮窗 tab 都读它；
     * 切换 tab 时写回此字段，状态栏随即只显示该分类，浮窗关闭再打开也能还原。
     */
    @Volatile
    var activeCategoryFilter: AssetCategory? = null

    // ── 新浪熔断：连续失败达到阈值后短期直走兜底源，避免被限流时反复重试放大压力 ──
    private var sinaFailStreak = 0
    private var sinaCooldownUntil = 0L
    private val SINA_FAIL_THRESHOLD = 3
    private val SINA_COOLDOWN_MS = 5L * 60 * 1000
    // 新浪主源分类（腾讯兜底）：A股 / 场内ETF——新浪实时且稳定，作主源
    private val SINA_CATEGORIES = setOf(
        AssetCategory.A_SHARE, AssetCategory.FUND_ONSHORE
    )
    // 腾讯主源分类（新浪兜底）：港股——实测新浪 hq.sinajs.cn 港股接口在盘中仍停留在
    // 盘前快照（现价=昨收、涨跌幅=0、时间戳卡 09:19），HTTP 仍 200 导致插件不触发降级，
    // 港股永远显示灰色 0%；而腾讯 qt.gtimg.cn 港股实时准确（实测阿里+0.35%、美团+2.06%），
    // 故港股优先腾讯。
    private val TENCENT_PRIMARY_CATEGORIES = setOf(
        AssetCategory.HK_STOCK
    )

    // 刷新回调（UI 注册，数据更新后在 EDT 调用）
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val executor: ScheduledExecutorService = Executors.newScheduledThreadPool(2) { r ->
        Thread(r, "MarketWatcherScheduler").apply { isDaemon = true }
    }
    private var scheduledFuture: ScheduledFuture<*>? = null

    // ── 生命周期 ────────────────────────────────────────────────────

    fun start() {
        // 启动时用持久化配置初始化生效列表，但「仅当为空」——
        // 避免浮窗因显隐切换被重建（install 重新调用 start）时覆盖掉未 Apply 的运行时添加。
        if (liveItemsRef.get().isEmpty()) {
            liveItemsRef.set(MarketWatcherSettings.instance.getWatchItems())
        }
        reschedule(getIntervalSeconds())
    }

    fun manualRefresh() {
        val interval = getIntervalSeconds()
        if (interval <= 0) {
            scheduledFuture?.cancel(false)
            executor.execute { fetchAll() }
        } else {
            reschedule(interval)
        }
    }

    fun reschedule(intervalSeconds: Long) {
        scheduledFuture?.cancel(false)
        if (intervalSeconds <= 0) return
        scheduledFuture = executor.scheduleWithFixedDelay(
            { fetchAll() }, 0L, intervalSeconds, TimeUnit.SECONDS
        )
    }

    fun stop() {
        scheduledFuture?.cancel(false)
        executor.shutdown()
    }

    override fun dispose() {
        stop()
    }

    // ── 数据抓取 ────────────────────────────────────────────────────

    /** 验证标的是否可抓取（设置页添加前调用） */
    fun validateSymbol(item: WatchItem): ValidationResult {
        return try {
            when (item.category) {
                AssetCategory.FUND_OFFSHORE -> {
                    // 主源：新浪 fu_ 当天估值；兜底源：东财持仓（含本地估算）。
                    // 任一成功即视为有效；两源都取不到时【宽松放行】——用户在「基金(场外)」
                    // 下输入的 6 位代码即视为有效自选，网络抖动不应阻断添加，估值在下次
                    // 刷新时补齐（状态栏/浮窗会显示「待获取」）。仅当代码明显非法才拒绝。
                    val sina = runCatching { fetchOffshoreSina(item.symbol) }.getOrNull()
                    if (sina != null && !sina.failed) ValidationResult.Valid(item)
                    else {
                        val h = runCatching { FundHoldingCache.instance.getHoldings(item.symbol) }.getOrNull()
                        if (h != null) ValidationResult.Valid(item)
                        else ValidationResult.Valid(item)
                    }
                }
                else -> {
                    val q = fetchOne(item)
                    if (q.failed) ValidationResult.Invalid(q.failReason.ifBlank { "标的不存在或获取失败" })
                    else ValidationResult.Valid(item)
                }
            }
        } catch (e: Exception) {
            LOG.warn("标的一样校验异常 category=${item.category} symbol=${item.symbol}", e)
            ValidationResult.Invalid(e.message ?: "验证失败")
        }
    }

    private val LOG = Logger.getInstance(QuoteService::class.java)

    /**
     * 行情刷新入口。
     * 用 runCatching 兜住整个抓取流程：ScheduledExecutorService 规定任务抛未捕获异常会
     * 取消后续全部执行——一旦某次刷新因意外抛错，自动刷新将永久停摆、只能手动 ↻ 续命。
     * 因此此处保证异常不外泄，异常时沿用上次数据并仅记录日志。
     */
    private fun fetchAll() {
        runCatching { fetchAllInternal() }
            .onFailure { LOG.warn("行情刷新异常，本次沿用上次数据", it) }
    }

    private fun fetchAllInternal() {
        val items = liveItemsRef.get()
            .filter { it.category != AssetCategory.US_STOCK } // 美股支持已下架，跳过且不进入展示
        if (items.isEmpty()) {
            quotesRef.set(emptyList())
            notifyListeners()
            return
        }

        val results = mutableListOf<QuoteData>()
        val now = System.currentTimeMillis()
        var sinaHadSuccess = false

        // 1) 新浪主源组（A股 / 场内ETF）：新浪批量为主，失败项整批降级腾讯批量
        val sinaItems = items.filter { it.category in SINA_CATEGORIES }
        if (sinaItems.isNotEmpty()) {
            val sinaMap = if (sinaAvailable()) fetchSinaBatch(sinaItems.map { it.symbol }) else emptyMap()
            sinaHadSuccess = sinaHadSuccess || sinaMap.values.any { !it.failed }
            val tencentFallbacks = mutableListOf<WatchItem>()
            for (item in sinaItems) {
                val q = sinaMap[item.symbol]
                if (q != null && !q.failed) results.add(q.copy(category = item.category, updatedAt = now))
                else tencentFallbacks.add(item)
            }
            if (tencentFallbacks.isNotEmpty()) {
                val tMap = fetchTencentBatch(tencentFallbacks.map { it.symbol })
                for (item in tencentFallbacks) {
                    val q = tMap[item.symbol] ?: failedQuote(item.symbol)
                    results.add(q.copy(category = item.category, updatedAt = now))
                }
            }
        }

        // 1.5) 腾讯主源组（港股）：腾讯批量为主，失败项降级新浪批量。
        //      新浪港股接口盘中不推送实时数据（恒为盘前快照），故港股优先腾讯，
        //      避免恒显示灰色 0%。腾讯失败时回退新浪（仍尊重新浪熔断冷却）。
        val tencentItems = items.filter { it.category in TENCENT_PRIMARY_CATEGORIES }
        if (tencentItems.isNotEmpty()) {
            val tMap = fetchTencentBatch(tencentItems.map { it.symbol })
            val sinaFallbacks = mutableListOf<WatchItem>()
            for (item in tencentItems) {
                val q = tMap[item.symbol]
                if (q != null && !q.failed) results.add(q.copy(category = item.category, updatedAt = now))
                else sinaFallbacks.add(item)
            }
            if (sinaFallbacks.isNotEmpty()) {
                val sinaMap = if (sinaAvailable()) fetchSinaBatch(sinaFallbacks.map { it.symbol }) else emptyMap()
                sinaHadSuccess = sinaHadSuccess || sinaMap.values.any { !it.failed }
                for (item in sinaFallbacks) {
                    val q = sinaMap[item.symbol] ?: failedQuote(item.symbol)
                    results.add(q.copy(category = item.category, updatedAt = now))
                }
            }
        }

        // 2) 场外基金：新浪 fu_ 批量为主，失败项降级东财持仓 + 腾讯股价本地估算
        val offshoreItems = items.filter { it.category == AssetCategory.FUND_OFFSHORE }
        if (offshoreItems.isNotEmpty()) {
            val fuMap = if (sinaAvailable()) fetchOffshoreSinaBatch(offshoreItems.map { it.symbol }) else emptyMap()
            sinaHadSuccess = sinaHadSuccess || fuMap.values.any { !it.failed }
            for (item in offshoreItems) {
                val q = fuMap[item.symbol]
                if (q != null && !q.failed) {
                    results.add(q.copy(category = AssetCategory.FUND_OFFSHORE, updatedAt = now))
                } else {
                    results.add(estimateFallback(item.symbol).copy(category = AssetCategory.FUND_OFFSHORE, updatedAt = now))
                }
            }
        }

        recordSinaResult(sinaHadSuccess)

        // 按 watchItems 顺序重建：优先本次新数据，整批失败/超时的项保留旧值（含旧时间戳）
        val resultMap = results.associateBy { it.symbol }
        val old = quotesRef.get()
        val newQuotes = items.mapNotNull { item ->
            resultMap[item.symbol] ?: old.find { it.symbol == item.symbol }
        }
        quotesRef.set(newQuotes)
        notifyListeners()
    }

    private fun notifyListeners() {
        ApplicationManager.getApplication().invokeLater {
            listeners.forEach { it() }
        }
    }

    /** 按类别调度 Parser：主源优先，失败自动降级到兜底源 */
    private fun fetchOne(item: WatchItem): QuoteData {
        val q = when (item.category) {
            AssetCategory.A_SHARE, AssetCategory.FUND_ONSHORE -> {
                val primary = fetchVia(sinaParser, item.symbol)
                if (!primary.failed) primary else fetchVia(tencentParser, item.symbol)
            }
            // 港股优先腾讯（新浪港股盘中不推送实时数据），腾讯失败再回退新浪
            AssetCategory.HK_STOCK -> {
                val primary = fetchVia(tencentParser, item.symbol)
                if (!primary.failed) primary else fetchVia(sinaParser, item.symbol)
            }
            AssetCategory.US_STOCK -> failedQuote(item.symbol) // 美股支持已下架
            AssetCategory.FUND_OFFSHORE -> {
                val primary = fetchOffshoreSina(item.symbol)
                if (!primary.failed) primary else estimateFallback(item.symbol)
            }
        }
        return q.copy(category = item.category)
    }

    private fun fetchVia(p: QuoteParser, symbol: String): QuoteData {
        return try {
            val url = p.buildUrl(symbol)
            val req = Request.Builder().url(url).build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return QuoteData(symbol, symbol, 0.0, 0.0, 0.0, true, "HTTP ${resp.code}")
                resp.body?.string() ?: ""
            }
            p.parse(symbol, body)
        } catch (e: Exception) {
            // 把异常类型+host 带进 failReason，用户在「添加失败」提示里即可看到根因
            // （UnknownHostException=DNS/防火墙拦截；SocketTimeoutException=连接被静默丢弃；
            //  SSLHandshakeException=证书问题）
            val host = runCatching { p.buildUrl(symbol).let { java.net.URI(it).host } }.getOrNull() ?: "?"
            LOG.warn("行情抓取失败 host=$host symbol=$symbol", e)
            QuoteData(symbol, symbol, 0.0, 0.0, 0.0, true,
                "${e.javaClass.simpleName}: ${e.message ?: "网络异常"} ($host)")
        }
    }

    /** 场外基金主源：新浪 fu_ 当天估值（单只，用于添加前校验） */
    private fun fetchOffshoreSina(code: String): QuoteData =
        fetchOffshoreSinaBatch(listOf(code))[code]
            ?: QuoteData(code, code, 0.0, 0.0, 0.0, true, "无数据")

    /**
     * 场外基金兜底源（新浪关闭时）：东财 jjcc 持仓 + 腾讯个股价本地估算当天估值。
     * 完全不依赖新浪——持仓来自东财、个股实时涨跌来自腾讯。
     */
    private fun estimateFallback(code: String): QuoteData =
        fundOffshoreParser.estimate(code) { codes -> fetchTencentBatch(codes) }

    /** 新浪批量抓取（一次请求多只 A 股 / 港股 / ETF），分块避免 URL 过长 */
    fun fetchSinaBatch(codes: List<String>): Map<String, QuoteData> {
        if (codes.isEmpty()) return emptyMap()
        val out = mutableMapOf<String, QuoteData>()
        codes.chunked(100).forEach { chunk ->
            val url = "https://hq.sinajs.cn/list=" + chunk.joinToString(",") { it.lowercase() }
            val req = Request.Builder().url(url).build()
            runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string()?.let { out.putAll(sinaParser.parseBatchBody(it)) }
                }
            }
        }
        return out
    }

    /** 腾讯批量抓取（一次请求多只 A 股 / 港股 / ETF），作为新浪的兜底源 */
    fun fetchTencentBatch(codes: List<String>): Map<String, QuoteData> {
        if (codes.isEmpty()) return emptyMap()
        val url = "https://qt.gtimg.cn/q=" + codes.joinToString(",") { it.lowercase() }
        val req = Request.Builder().url(url).build()
        return try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyMap()
                else resp.body?.string()?.let { tencentParser.parseBatchBody(it) } ?: emptyMap()
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /** 场外基金新浪 fu_ 批量抓取（一次请求多只），分块避免 URL 过长 */
    private fun fetchOffshoreSinaBatch(codes: List<String>): Map<String, QuoteData> {
        if (codes.isEmpty()) return emptyMap()
        val out = mutableMapOf<String, QuoteData>()
        codes.chunked(50).forEach { chunk ->
            val url = "https://hq.sinajs.cn/list=" + chunk.joinToString(",") { "fu_$it" }
            val req = Request.Builder().url(url).build()
            runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string()?.let { out.putAll(sinaParser.parseOffshoreBatch(it)) }
                }
            }
        }
        return out
    }

    /** 新浪熔断状态：冷却期内视为不可用，直接走兜底源 */
    private fun sinaAvailable(): Boolean = System.currentTimeMillis() >= sinaCooldownUntil

    /** 记录新浪整批成败：成功清零连败；失败累加，达阈值则开启冷却 */
    private fun recordSinaResult(ok: Boolean) {
        val now = System.currentTimeMillis()
        if (now < sinaCooldownUntil) return // 冷却期内不计入，避免一直累加
        if (ok) {
            sinaFailStreak = 0
        } else {
            sinaFailStreak++
            if (sinaFailStreak >= SINA_FAIL_THRESHOLD) sinaCooldownUntil = now + SINA_COOLDOWN_MS
        }
    }

    private fun failedQuote(symbol: String) =
        QuoteData(symbol, symbol, 0.0, 0.0, 0.0, failed = true, failReason = "获取失败")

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
