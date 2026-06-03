package com.marketwatcher.ui

import com.intellij.ui.JBColor
import com.marketwatcher.service.QuoteData
import com.marketwatcher.service.SymbolType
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

    init {
        val rowCount = quotes.size
        preferredSize = Dimension(300, minOf(360, 36 + rowCount * 24 + 8))
        background = JBColor.background()

        // 列定义：名称 · 涨跌幅 · 现价（一眼知道是什么标的）
        val colNames = arrayOf("名称", "涨跌幅", "现价")
        val data: Array<Array<Any>> = quotes.map { q ->
            arrayOf<Any>(
                if (q.failed || q.name.isBlank()) SymbolType.toDisplay(q.symbol) else q.name,
                q.toPctText(),
                q.toPriceText()
            )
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

        // 列宽
        table.columnModel.getColumn(0).preferredWidth = 130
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
                if (this is JLabel) {
                    text = "<html><u>$value</u></html>"
                }
            }
        }

        // 涨跌幅列：右对齐，涨红跌绿
        table.columnModel.getColumn(1).cellRenderer = object : DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(
                table: JTable, value: Any, isSelected: Boolean,
                hasFocus: Boolean, row: Int, col: Int
            ) = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, col).also {
                val q = quotes.getOrNull(row)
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
                if (row < 0 || row >= quotes.size) return
                val symbol = quotes[row].symbol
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

        add(JScrollPane(table).apply {
            border = BorderFactory.createEmptyBorder()
            background = JBColor.background()
        }, BorderLayout.CENTER)
    }

    /**
     * 根据 symbol 拼接东方财富详情页 URL：
     * - A股（sh/sz 开头）→ quote.eastmoney.com
     * - 基金（6位数字）→ fund.eastmoney.com
     * - 港股（hk 开头）→ quote.eastmoney.com
     * - 美股（纯字母）→ quote.eastmoney.com/us
     * - 其他 → null（不跳转）
     */
    private fun buildDetailUrl(symbol: String): String? {
        return when {
            symbol.startsWith("sh", ignoreCase = true) ->
                "https://quote.eastmoney.com/${symbol}.html"
            symbol.startsWith("sz", ignoreCase = true) ->
                "https://quote.eastmoney.com/${symbol}.html"
            symbol.startsWith("hk", ignoreCase = true) ->
                "https://quote.eastmoney.com/${symbol}.html"
            symbol.matches(Regex("^\\d{6}$")) ->
                "https://fund.eastmoney.com/${symbol}.html"
            symbol.matches(Regex("^[A-Za-z][A-Za-z0-9.\\-]{0,9}$")) ->
                "https://quote.eastmoney.com/us${symbol.uppercase()}.html"
            else -> null
        }
    }
}
