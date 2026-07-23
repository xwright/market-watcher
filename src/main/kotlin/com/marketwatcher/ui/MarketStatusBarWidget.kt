package com.marketwatcher.ui

import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.util.Consumer
import com.marketwatcher.service.QuoteData
import com.marketwatcher.service.QuoteService
import com.marketwatcher.settings.MarketWatcherConfigurable
import com.marketwatcher.settings.MarketWatcherSettings
import java.awt.Point
import java.awt.event.MouseEvent
import java.util.Timer
import java.util.TimerTask
import javax.swing.SwingUtilities

/**
 * 状态栏 Widget（TextPresentation）：
 *  - 显示置顶标的涨跌幅行情
 *  - 右侧 [↻] 刷新按钮 + [⚙] 设置按钮（通过点击位置区分）
 *  - 点击行情区弹出浮窗
 *  - 按钮文本左右各 1 空格，点击区由 stringWidth 精确计算
 */
class MarketStatusBarWidget : StatusBarWidget, StatusBarWidget.TextPresentation {

    companion object {
        const val WIDGET_ID = "MarketWatcherStatusBar"
        private var started = false
        internal var instance: MarketStatusBarWidget? = null
    }

    private var statusBar: StatusBar? = null
    private val service = QuoteService.instance

    // 滚动轮播状态
    private var scrollIndex = 0
    private var scrollTimer: Timer? = null

    private val dataListener: () -> Unit = {
        SwingUtilities.invokeLater { statusBar?.updateWidget(WIDGET_ID) }
    }

    // ── StatusBarWidget ──────────────────────────────────────────

    override fun ID(): String = WIDGET_ID

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        instance = this
        service.addListener(dataListener)
        if (!started) {
            started = true
            service.start()
        }
        restartScroll()
        statusBar.updateWidget(WIDGET_ID)
        // 若上次处于隐藏状态，启动即物理移除自身（防偷看状态持久化）
        if (!MarketWatcherSettings.instance.state.widgetVisible) {
            SwingUtilities.invokeLater { VisibilityController.applyInitialVisibility(statusBar) }
        }
    }

    override fun dispose() {
        service.removeListener(dataListener)
        scrollTimer?.cancel()
        scrollTimer = null
        if (instance == this) instance = null
    }

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    // ── TextPresentation ─────────────────────────────────────────

    /** 按钮文本（两侧各 1 空格，点击区由 stringWidth 按同一拼接串精确计算，窄而不错位） */
    private val REFRESH_BTN = " ↻ "
    private val SETTINGS_BTN = " ⚙ "

    override fun getText(): String {
        return "${currentDisplayText()}  $REFRESH_BTN $SETTINGS_BTN"
    }

    /** 当前视图下的行情列表：受全局分类筛选（activeCategoryFilter）约束 */
    private fun displayQuotes(): List<QuoteData> {
        val all = service.quotes
        val f = service.activeCategoryFilter
        return if (f == null) all else all.filter { it.category == f }
    }

    /** 当前应显示的行情文本：开启滚动且多只时轮播并加 (i/n) 序号 */
    private fun currentDisplayText(): String {
        val quotes = displayQuotes()
        if (quotes.isEmpty()) return "---"
        val settings = MarketWatcherSettings.instance.state
        val (q, base) = if (settings.enableScroll && quotes.size > 1) {
            val n = quotes.size
            val idx = scrollIndex % n
            quotes[idx] to "${quotes[idx].toStatusText()} (${idx + 1}/$n)"
        } else {
            quotes.first() to quotes.first().toStatusText()
        }
        return if (q.isStale(staleThresholdMs())) "$base ⚠" else base
    }

    /** 陈旧阈值：默认刷新间隔的 2 倍（纯手动模式按 30s 计） */
    private fun staleThresholdMs(): Long {
        val s = MarketWatcherSettings.instance.state.refreshIntervalSeconds
        val base = if (s <= 0) 30 else s
        return base * 2L * 1000L
    }

    /**
     * 按当前设置重启滚动轮播定时器。
     * 设置页 Apply 时调用此方法与行情刷新解耦，使滚动开关/间隔即时生效。
     */
    fun restartScroll() {
        scrollTimer?.cancel()
        scrollTimer = null
        val settings = MarketWatcherSettings.instance.state
        if (settings.enableScroll && displayQuotes().size > 1) {
            val intervalMs = settings.scrollIntervalSeconds.coerceIn(1, 30) * 1000L
            val timer = Timer("MarketWatcherScroll", true)
            timer.schedule(object : TimerTask() {
                override fun run() {
                    val n = displayQuotes().size
                    if (n > 1) {
                        scrollIndex = (scrollIndex + 1) % n
                        SwingUtilities.invokeLater { statusBar?.updateWidget(WIDGET_ID) }
                    }
                }
            }, intervalMs, intervalMs)
            scrollTimer = timer
        }
    }

    /**
     * 分类筛选变化（浮窗 tab 切换触发）：重置轮播位置并即时刷新状态栏，
     * 使「缩略显示 / 滚动轮播」都只展示该分类。
     */
    fun onFilterChanged() {
        scrollIndex = 0
        statusBar?.updateWidget(WIDGET_ID)
        restartScroll()
    }

    override fun getAlignment(): Float = 0f

    override fun getTooltipText(): String = "点击行情弹出详情 · ↻ 刷新 · ⚙ 设置"

    override fun getClickConsumer(): Consumer<MouseEvent> {
        return Consumer { e ->
            val comp = e.component ?: return@Consumer
            val metrics = comp.getFontMetrics(comp.font) ?: return@Consumer
            val x = e.x

            val statusText = currentDisplayText()

            // 分段计算：行情区结束、刷新区结束
            val part1End = metrics.stringWidth("$statusText  ")
            val part2End = metrics.stringWidth("$statusText  $REFRESH_BTN ")

            when {
                x < part1End -> showPopup(e)
                x < part2End -> { service.manualRefresh(); statusBar?.updateWidget(WIDGET_ID) }
                else -> openSettings()
            }
        }
    }

    // ── Actions ──────────────────────────────────────────────────

    private fun openSettings() {
        val project = statusBar?.project ?: return
        // applicationConfigurable 的 id 嵌套在 tools 下，完整路径为 "tools.$id"
        ShowSettingsUtil.getInstance().showSettingsDialog(project, "tools.com.marketwatcher.settings")
    }

    private fun showPopup(e: MouseEvent) {
        val comp = e.component ?: return
        val panel = QuotePopupPanel(service.quotes.toList())
        val popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, null)
            .setTitle("Market Watcher")
            .setMovable(true)
            .setResizable(false)
            .setFocusable(true)
            .createPopup()
        popup.show(com.intellij.ui.awt.RelativePoint(comp, Point(comp.width / 2, 0)))
    }
}
