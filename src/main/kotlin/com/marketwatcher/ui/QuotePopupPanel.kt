package com.marketwatcher.ui

import com.intellij.ui.JBColor
import com.marketwatcher.service.AssetCategory
import com.marketwatcher.service.QuoteData
import com.marketwatcher.service.QuoteService
import com.marketwatcher.settings.MarketWatcherSettings
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.net.URI
import javax.swing.*
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.DefaultTableModel

/**
 * 行情浮窗面板：极简三列（名称 · 涨跌幅% · 现价）
 *
 * - 名称列超链接样式，点击可跳转东方财富详情页
 * - 涨红跌绿（A股惯例），跟随 IDE 主题
 * - 现价列：暗色主题用亮灰色，亮色主题用深灰色，保证可读性
 * - 多分类时顶部出现分类 tab（全部 + 各分类），点击即时筛选，避免长列表混杂
 */
class QuotePopupPanel(private val quotes: List<QuoteData>) : JPanel(BorderLayout()) {

    companion object {
        // 涨：红；跌：绿（A股惯例）
        val COLOR_RISE: Color get() = if (JBColor.isBright()) Color(0xCC0000) else Color(0xFF5555)
        val COLOR_FALL: Color get() = if (JBColor.isBright()) Color(0x007700) else Color(0x44CC66)
        val COLOR_FLAT: Color get() = if (JBColor.isBright()) Color(0x888888) else Color(0xAAAAAA)

        // 现价列颜色：暗色主题用亮灰，亮色主题用深灰
        val COLOR_PRICE: Color get() = if (JBColor.isBright()) Color(0x555555) else Color(0xCCCCCC)

        // 名称列超链接颜色
        val COLOR_LINK: Color get() = if (JBColor.isBright()) Color(0x0066CC) else Color(0x589DF6)
    }

    /**
     * 分类 tab：固定显示「全部 + 各业务分类」（A股 / 港股 / 基金场内 / 基金场外），
     * 与是否有数据无关（第一性原理：tab 只是导航入口，不应随数据增减而闪烁或消失）。
     * 已下架的美股不显示。
     */
    private val presentCats: List<AssetCategory> =
        AssetCategory.values().filter { it != AssetCategory.US_STOCK }

    /**
     * 上次记忆的分类筛选（来自全局 activeCategoryFilter）：
     * - 若该分类当前已无数据，则回退为「全部」并清空筛选
     * - 关闭浮窗再打开时，仍停在用户上次选中的 tab
     */
    private val initialCat: AssetCategory? = run {
        val f = QuoteService.instance.activeCategoryFilter
        if (f != null && presentCats.contains(f)) f
        else { QuoteService.instance.activeCategoryFilter = null; null }
    }

    private val showTabs = presentCats.size > 1
    private val tableHolder = JPanel(BorderLayout())

    /** 浮窗宽度：至少 300，若 tab 单行总宽更大则自动加宽，确保 5 个 tab 一行全显示 */
    private var popupWidth = 300

    /** 陈旧阈值：默认刷新间隔的 2 倍（纯手动模式按 30s 计） */
    private val staleThresholdMs: Long = run {
        val s = MarketWatcherSettings.instance.state.refreshIntervalSeconds
        (if (s <= 0) 30 else s) * 2L * 1000L
    }

    init {
        background = JBColor.background()
        // 先建 tab 栏以测量单行实际总宽，再据此决定浮窗宽度（保证 5 个 tab 一行全显示）
        val tabBar = if (showTabs) buildTabBar() else null
        popupWidth = maxOf(300, (tabBar?.preferredSize?.width ?: 0) + 8)
        // 尺寸按「全部」视图（始终是最大子集）固定，切换分类不跳动；至少留 1 行高度
        val tabH = if (showTabs) 22 else 0
        val rows = maxOf(quotes.size, 1)
        preferredSize = Dimension(popupWidth, minOf(360, 36 + rows * 24 + 8) + tabH)
        if (tabBar != null) add(tabBar, BorderLayout.NORTH)
        add(tableHolder, BorderLayout.CENTER)
        showCategory(initialCat)
    }

    // ── 分类 tab 栏 ────────────────────────────────────────────────

    private fun buildTabBar(): JComponent {
        // 单行不换行布局：用 BoxLayout 横向排列，确保 5 个 tab 始终在一行（不裁剪/不折行）
        val bar = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            background = JBColor.background()
            alignmentX = Component.LEFT_ALIGNMENT
        }
        val cats: List<AssetCategory?> = listOf(null) + presentCats
        val buttons = mutableListOf<JButton>()
        cats.forEachIndexed { idx, cat ->
            val btn = JButton(if (cat == null) "全部" else cat.label).apply {
                isFocusPainted = false
                isBorderPainted = false
                isContentAreaFilled = false
                isOpaque = false
                margin = Insets(0, 3, 0, 3)
                font = font.deriveFont(10f)
            }
            btn.addActionListener {
                buttons.forEach { b -> styleButton(b, b === btn) }
                applyFilter(cat)
                showCategory(cat)
            }
            buttons.add(btn)
            bar.add(btn)
            if (idx < cats.size - 1) bar.add(Box.createHorizontalStrut(5))
        }
        // 选中上次记忆的 tab（首次为「全部」）
        val selected = buttons.firstOrNull { b ->
            if (initialCat == null) b.text == "全部" else b.text == initialCat.label
        } ?: buttons.first()
        buttons.forEach { b -> styleButton(b, b === selected) }
        return bar
    }

    /** 切换分类 tab 时，同步到全局筛选，使状态栏滚动 / 缩略也只显示该分类 */
    private fun applyFilter(cat: AssetCategory?) {
        QuoteService.instance.activeCategoryFilter = cat
        MarketStatusBarWidget.instance?.onFilterChanged()
    }

    /** 朴素文字 tab：选中=蓝色加粗，未选=灰色，无底色无边框 */
    private fun styleButton(btn: JButton, selected: Boolean) {
        if (selected) {
            btn.foreground = COLOR_LINK
            btn.font = btn.font.deriveFont(Font.BOLD)
        } else {
            btn.foreground = COLOR_FLAT
            btn.font = btn.font.deriveFont(Font.PLAIN)
        }
    }

    /** 切换到指定分类（null = 全部），重建表格内容 */
    private fun showCategory(cat: AssetCategory?) {
        val list = if (cat == null) quotes else quotes.filter { it.category == cat }
        tableHolder.removeAll()
        tableHolder.add(buildScrollPane(list), BorderLayout.CENTER)
        tableHolder.revalidate()
        tableHolder.repaint()
    }

    // ── 表格构建 ──────────────────────────────────────────────────

    private fun buildScrollPane(list: List<QuoteData>): JScrollPane {
        val colNames = arrayOf("名称", "涨跌幅", "现价")
        val data: Array<Array<Any>> = if (list.isEmpty()) {
            arrayOf(arrayOf<Any>("暂无数据", "", ""))
        } else list.map { q ->
            arrayOf<Any>(displayName(q), q.toPctText(), q.toPriceText())
        }.toTypedArray()

        val model = object : DefaultTableModel(data, colNames) {
            override fun isCellEditable(row: Int, col: Int) = false
        }

        val table = JTable(model)
        table.setShowGrid(false)
        table.intercellSpacing = Dimension(0, 0)
        table.rowHeight = 23
        table.tableHeader.isVisible = false
        table.font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        table.background = JBColor.background()
        table.foreground = JBColor.foreground()
        table.selectionBackground = JBColor.background()
        table.selectionForeground = JBColor.foreground()

        table.columnModel.getColumn(0).preferredWidth = maxOf(100, popupWidth - 165)
        table.columnModel.getColumn(1).preferredWidth = 85
        table.columnModel.getColumn(2).preferredWidth = 80

        // 名称列：左对齐，超链接样式（可点击跳转东方财富）
        table.columnModel.getColumn(0).cellRenderer = object : DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(
                table: JTable, value: Any, isSelected: Boolean,
                hasFocus: Boolean, row: Int, col: Int
            ) = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, col).also {
                foreground = COLOR_LINK
                background = JBColor.background()
                horizontalAlignment = SwingConstants.LEFT
                text = "<html><u>${escapeHtml(value.toString())}</u></html>"
                toolTipText = list.getOrNull(row)?.estimateTooltip()
            }
        }

        // 涨跌幅列：右对齐，涨红跌绿
        table.columnModel.getColumn(1).cellRenderer = object : DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(
                table: JTable, value: Any, isSelected: Boolean,
                hasFocus: Boolean, row: Int, col: Int
            ) = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, col).also {
                val q = list.getOrNull(row)
                foreground = when {
                    q == null || q.failed -> COLOR_FLAT
                    q.changePct > 0 -> COLOR_RISE
                    q.changePct < 0 -> COLOR_FALL
                    else -> COLOR_FLAT
                }
                background = JBColor.background()
                horizontalAlignment = SwingConstants.RIGHT
            }
        }

        // 现价列：右对齐，固定亮灰（暗色主题下清晰可见）
        table.columnModel.getColumn(2).cellRenderer = object : DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(
                table: JTable, value: Any, isSelected: Boolean,
                hasFocus: Boolean, row: Int, col: Int
            ) = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, col).also {
                foreground = COLOR_PRICE
                background = JBColor.background()
                horizontalAlignment = SwingConstants.RIGHT
            }
        }

        // 鼠标交互：悬停名称列显示手型光标，点击整行打开东方财富详情页
        val mouseHandler = object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val col = table.columnAtPoint(e.point)
                table.cursor = if (col == 0) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                    else Cursor.getDefaultCursor()
            }

            override fun mouseClicked(e: MouseEvent) {
                val row = table.rowAtPoint(e.point)
                if (row < 0 || row >= list.size) return
                val symbol = list[row].symbol
                val url = buildDetailUrl(symbol)
                if (url != null) {
                    try {
                        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                            Desktop.getDesktop().browse(URI(url))
                        }
                    } catch (_: Exception) {
                        // 打开浏览器失败，静默忽略
                    }
                }
            }
        }
        table.addMouseListener(mouseHandler)
        table.addMouseMotionListener(mouseHandler)

        return JScrollPane(table).apply {
            border = BorderFactory.createEmptyBorder()
            background = JBColor.background()
        }
    }

    /** 名称列显示：场外估算追加「估」标记；数据陈旧追加「⚠延迟」 */
    private fun displayName(q: QuoteData): String {
        val base = if (q.failed || q.name.isBlank()) q.symbol else q.name
        val est = if (q.isEstimated) " 〔估〕" else ""
        val stale = if (q.isStale(staleThresholdMs)) " ⚠延迟" else ""
        return "$base$est$stale"
    }

    /**
     * 根据 symbol 拼接东方财富详情页 URL：
     * - A股（sh/sz 开头）→ quote.eastmoney.com/{symbol}.html
     * - 基金（6位数字）→ fund.eastmoney.com/{symbol}.html
     * - 港股（hk 开头）→ quote.eastmoney.com/hk/{5位代码}.html（真实路径带 /hk/ 段，且不含 hk 前缀；
     *   直接套 A股样式 quote.eastmoney.com/hk00700.html 会 404）
     * - 美股（纯字母）→ quote.eastmoney.com/us{代码}.html（美股分类已下架，仅作兼容保留）
     * - 其他 → null（不跳转）
     */
    private fun buildDetailUrl(symbol: String): String? {
        return when {
            symbol.startsWith("sh", ignoreCase = true) ->
                "https://quote.eastmoney.com/${symbol}.html"
            symbol.startsWith("sz", ignoreCase = true) ->
                "https://quote.eastmoney.com/${symbol}.html"
            symbol.startsWith("hk", ignoreCase = true) ->
                "https://quote.eastmoney.com/hk/${symbol.drop(2)}.html"
            symbol.matches(Regex("^\\d{6}$")) ->
                "https://fund.eastmoney.com/${symbol}.html"
            symbol.matches(Regex("^[A-Za-z][A-Za-z0-9.\\-]{0,9}$")) ->
                "https://quote.eastmoney.com/us${symbol.uppercase()}.html"
            else -> null
        }
    }

    /** 转义 HTML 特殊字符，避免基金名含 & < > 时破坏表格渲染 */
    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
