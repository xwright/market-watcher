package com.marketwatcher.ui

import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.util.Consumer
import com.marketwatcher.service.QuoteService
import com.marketwatcher.settings.MarketWatcherConfigurable
import java.awt.Point
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/**
 * 状态栏 Widget（TextPresentation）：
 *  - 显示置顶标的涨跌幅行情
 *  - 右侧 [↻] 刷新按钮 + [⚙] 设置按钮（通过点击位置区分）
 *  - 点击行情区弹出浮窗
 *  - 按钮文本加大间距避免误触
 */
class MarketStatusBarWidget : StatusBarWidget, StatusBarWidget.TextPresentation {

    companion object {
        const val WIDGET_ID = "MarketWatcherStatusBar"
        private var started = false
    }

    private var statusBar: StatusBar? = null
    private val service = QuoteService.instance

    private val dataListener: () -> Unit = {
        SwingUtilities.invokeLater { statusBar?.updateWidget(WIDGET_ID) }
    }

    // ── StatusBarWidget ──────────────────────────────────────────

    override fun ID(): String = WIDGET_ID

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        service.addListener(dataListener)
        if (!started) {
            started = true
            service.start()
        }
        statusBar.updateWidget(WIDGET_ID)
    }

    override fun dispose() {
        service.removeListener(dataListener)
    }

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    // ── TextPresentation ─────────────────────────────────────────

    /** 按钮文本（加大间距，让点击区域更宽） */
    private val REFRESH_BTN = "   ↻   "
    private val SETTINGS_BTN = "   ⚙   "

    override fun getText(): String {
        val quotes = service.quotes
        val statusText = if (quotes.isEmpty()) "---" else quotes.first().toStatusText()
        return "$statusText  $REFRESH_BTN $SETTINGS_BTN"
    }

    override fun getAlignment(): Float = 0f

    override fun getTooltipText(): String = "点击行情弹出详情 · ↻ 刷新 · ⚙ 设置"

    override fun getClickConsumer(): Consumer<MouseEvent> {
        return Consumer { e ->
            val comp = e.component ?: return@Consumer
            val metrics = comp.getFontMetrics(comp.font) ?: return@Consumer
            val x = e.x

            val quotes = service.quotes
            val statusText = if (quotes.isEmpty()) "---" else quotes.first().toStatusText()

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
