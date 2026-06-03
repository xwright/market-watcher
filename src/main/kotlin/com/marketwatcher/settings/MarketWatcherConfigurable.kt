package com.marketwatcher.settings

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.options.Configurable
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.marketwatcher.service.QuoteService
import com.marketwatcher.service.SymbolType
import com.marketwatcher.ui.SymbolSearchField
import java.awt.*
import java.io.File
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.table.AbstractTableModel

/**
 * Settings > Tools > Market Watcher
 *
 * 功能：
 *  - 两列表格：代码[类型] + 名称
 *  - 添加、删除、上移、下移
 *  - 刷新间隔配置
 *  - 导出/导入配置（JSON）
 */
class MarketWatcherConfigurable : Configurable {

    private var panel: JPanel? = null
    private val tableModel = SymbolTableModel()
    private lateinit var symbolTable: JTable
    private lateinit var searchField: SymbolSearchField
    private lateinit var intervalField: JBTextField

    private var dataListener: (() -> Unit)? = null
    private var initialized = false  // 防止 createComponent() 被重复调用时 listener 泄漏

    override fun getDisplayName(): String = "Market Watcher"

    override fun createComponent(): JPanel {
        val settings = MarketWatcherSettings.instance.state

        // ── 表格 ──────────────────────────────────────────────────
        tableModel.load(settings.symbols)

        symbolTable = JTable(tableModel).apply {
            setShowGrid(false)
            intercellSpacing = Dimension(0, 0)
            rowHeight = 24
            tableHeader.isVisible = true
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
            selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
            preferredScrollableViewportSize = Dimension(420, 200)
            columnModel.getColumn(0).preferredWidth = 150
            columnModel.getColumn(1).preferredWidth = 220
            (columnModel.getColumn(1).cellRenderer as? JLabel)?.horizontalAlignment = SwingConstants.LEFT
        }

        // 数据更新时刷新名称列（防重：createComponent 可能被多次调用）
        if (!initialized) {
            initialized = true
            dataListener = {
                SwingUtilities.invokeLater {
                    (0 until tableModel.rowCount).forEach { row ->
                        tableModel.fireTableCellUpdated(row, 1)
                    }
                }
            }
            dataListener?.let { QuoteService.instance.addListener(it) }
        }

        // ── 输入行 ──────────────────────────────────────────────
        searchField = SymbolSearchField { sym -> doAdd(sym) }

        val addBtn = JButton("添加").apply { addActionListener { doAdd(searchField.text) } }
        val removeBtn = JButton("删除").apply {
            addActionListener {
                val idx = symbolTable.selectedRow
                if (idx >= 0) {
                    tableModel.removeAt(idx)
                    val newSize = tableModel.rowCount
                    if (newSize > 0) symbolTable.setRowSelectionInterval(
                        minOf(idx, newSize - 1), minOf(idx, newSize - 1)
                    )
                }
            }
        }
        val upBtn = JButton("\u25b2 \u4e0a\u79fb").apply {
            addActionListener {
                val idx = symbolTable.selectedRow
                if (idx > 0) { tableModel.moveUp(idx); symbolTable.setRowSelectionInterval(idx - 1, idx - 1) }
            }
        }
        val downBtn = JButton("\u25bc \u4e0b\u79fb").apply {
            addActionListener {
                val idx = symbolTable.selectedRow
                if (idx >= 0 && idx < tableModel.rowCount - 1) { tableModel.moveDown(idx); symbolTable.setRowSelectionInterval(idx + 1, idx + 1) }
            }
        }

        val topHint = JLabel("<html><b>\u7b2c\u4e00\u884c = \u72b6\u6001\u680f\u7f6e\u9876\u663e\u793a</b></html>")

        val inputRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(JLabel("\u4ee3\u7801/\u540d\u79f0\uff1a"))
            add(searchField)
            add(addBtn)
            add(removeBtn)
            add(Box.createHorizontalStrut(8))
            add(upBtn)
            add(downBtn)
        }

        // ── 刷新间隔 ─────────────────────────────────────────────
        intervalField = JBTextField(settings.refreshIntervalSeconds.toString(), 5)
        val intervalRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(JLabel("\u81ea\u52a8\u5237\u65b0\u95f4\u9694\uff08\u79d2\uff0c\u8bbe\u4e3a0\u6216\u8d1f\u6570\u5219\u7eaf\u624b\u52a8\uff09\uff1a"))
            add(intervalField)
        }

        // ── 导入/导出 ────────────────────────────────────────────
        val exportBtn = JButton("\u5bfc\u51fa\u914d\u7f6e").apply {
            addActionListener { doExport() }
        }
        val importBtn = JButton("\u5bfc\u5165\u914d\u7f6e").apply {
            addActionListener { doImport() }
        }
        val ioRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(exportBtn)
            add(importBtn)
        }

        // ── 提示 ─────────────────────────────────────────────────
        val hint = JLabel(
            "<html><font color='gray' size='2'>" +
                    "\u652f\u6301\u4e2d\u6587/\u62fc\u97f3/\u4ee3\u7801\u641c\u7d22\u3002" +
                    "\u683c\u5f0f\uff1ash600519\u00b7 sz399006 \u00b7 hk00700 \u00b7 AAPL \u00b7 110022" +
                    "</font></html>"
        )

        panel = JPanel(BorderLayout(0, 6)).apply {
            border = BorderFactory.createEmptyBorder(10, 10, 10, 10)
            add(topHint, BorderLayout.NORTH)
            add(JBScrollPane(symbolTable), BorderLayout.CENTER)
            add(JPanel(BorderLayout(0, 6)).apply {
                add(inputRow, BorderLayout.NORTH)
                add(JPanel(GridLayout(3, 1, 0, 4)).apply {
                    add(intervalRow)
                    add(ioRow)
                    add(hint)
                }, BorderLayout.CENTER)
            }, BorderLayout.SOUTH)
        }
        return panel!!
    }

    // ── 添加标的 ─────────────────────────────────────────────────

    private fun doAdd(sym: String) {
        val symbol = sym.trim()
        if (symbol.isBlank()) return
        if (tableModel.contains(symbol)) { searchField.selectAll(); return }

        // 异步验证标的是否存在，避免阻塞 EDT
        searchField.setEnabled(false)
        searchField.setText("验证中...")
        Thread {
            try {
                val data = QuoteService.instance.validateSymbol(symbol)
                SwingUtilities.invokeLater {
                    searchField.setEnabled(true)
                    if (data.failed) {
                        searchField.setText("")
                        notify("标的不存在或获取失败：${data.failReason}", isError = true)
                    } else {
                        searchField.setText("")
                        tableModel.add(symbol)
                        symbolTable.setRowSelectionInterval(tableModel.rowCount - 1, tableModel.rowCount - 1)
                    }
                }
            } catch (e: Exception) {
                SwingUtilities.invokeLater {
                    searchField.setEnabled(true)
                    searchField.setText("")
                    notify("验证失败：${e.message}", isError = true)
                }
            }
        }.start()
    }

    // ── 导出配置 ─────────────────────────────────────────────────

    private fun doExport() {
        val settings = MarketWatcherSettings.instance.state
        val json = buildString {
            append("{\n")
            append("  \"symbols\": [")
            settings.symbols.forEachIndexed { i, sym ->
                if (i > 0) append(", ")
                append("\"$sym\"")
            }
            append("],\n")
            append("  \"refreshIntervalSeconds\": ${settings.refreshIntervalSeconds}\n")
            append("}")
        }
        val chooser = JFileChooser().apply {
            dialogTitle = "导出配置"
            selectedFile = File("market-watcher-config.json")
            fileFilter = FileNameExtensionFilter("JSON 配置文件", "json")
        }
        if (chooser.showSaveDialog(panel) == JFileChooser.APPROVE_OPTION) {
            val file = chooser.selectedFile
            file.writeText(json, Charsets.UTF_8)
            notify("导出成功：${file.absolutePath}")
        }
    }

    // ── 导入配置 ─────────────────────────────────────────────────

    private fun doImport() {
        val chooser = JFileChooser().apply {
            dialogTitle = "导入配置"
            fileFilter = FileNameExtensionFilter("JSON 配置文件", "json")
        }
        if (chooser.showOpenDialog(panel) == JFileChooser.APPROVE_OPTION) {
            try {
                val text = chooser.selectedFile.readText(Charsets.UTF_8)
                val map = parseSimpleJson(text)
                val symbols = (map["symbols"] as? List<*>)
                    ?.filterIsInstance<String>()
                    ?: emptyList()
                val interval = (map["refreshIntervalSeconds"] as? Number)?.toInt()

                if (symbols.isEmpty()) {
                    notify("导入失败：未找到有效的 symbols 列表", isError = true)
                    return
                }

                tableModel.load(symbols)
                interval?.let { intervalField.text = it.toString() }
                notify("导入成功：已加载 ${symbols.size} 个标的，点 Apply 生效")
            } catch (e: Exception) {
                notify("导入失败：${e.message}", isError = true)
            }
        }
    }

    // ── 简易 JSON 解析（无外部依赖） ──────────────────────────────

    private fun parseSimpleJson(text: String): Map<String, Any?> {
        val result = mutableMapOf<String, Any?>()
        val trimmed = text.trim().removePrefix("{").removeSuffix("}").trim()
        var i = 0
        while (i < trimmed.length) {
            // 跳过空白和逗号
            while (i < trimmed.length && trimmed[i] in " ,\t\n\r") i++
            if (i >= trimmed.length) break

            // 读取 key
            if (trimmed[i] != '"') { i++; continue }
            i++
            val keyStart = i
            while (i < trimmed.length && trimmed[i] != '"') i++
            val key = trimmed.substring(keyStart, i)
            i++ // skip closing "

            // 跳过冒号
            while (i < trimmed.length && trimmed[i] in " :\t") i++
            if (i >= trimmed.length) break

            // 读取 value
            val value: Any? = when {
                trimmed[i] == '"' -> {
                    i++
                    val vStart = i
                    while (i < trimmed.length && trimmed[i] != '"') i++
                    trimmed.substring(vStart, i).also { i++ }
                }
                trimmed[i] == '[' -> {
                    i++
                    val list = mutableListOf<String>()
                    while (i < trimmed.length && trimmed[i] != ']') {
                        while (i < trimmed.length && trimmed[i] in " ,\t\n\r") i++
                        if (trimmed[i] == '"') {
                            i++
                            val vStart = i
                            while (i < trimmed.length && trimmed[i] != '"') i++
                            list.add(trimmed.substring(vStart, i))
                            i++
                        } else {
                            i++
                        }
                    }
                    i++ // skip ]
                    list
                }
                trimmed[i].isDigit() || trimmed[i] == '-' -> {
                    val vStart = i
                    while (i < trimmed.length && (trimmed[i].isDigit() || trimmed[i] == '.' || trimmed[i] == '-')) i++
                    trimmed.substring(vStart, i).toIntOrNull() ?: trimmed.substring(vStart, i)
                }
                else -> {
                    i++; null
                }
            }
            result[key] = value
        }
        return result
    }

    // ── 通知 ────────────────────────────────────────────────────

    private fun notify(text: String, isError: Boolean = false) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Market Watcher")
            .createNotification(
                "Market Watcher", text,
                if (isError) NotificationType.ERROR else NotificationType.INFORMATION
            )
            .notify(null)
    }

    // ── Configurable 接口 ─────────────────────────────────────────

    override fun isModified(): Boolean {
        val state = MarketWatcherSettings.instance.state
        val currentInterval = intervalField.text.trim().toIntOrNull() ?: state.refreshIntervalSeconds
        return tableModel.getSymbols() != state.symbols ||
                currentInterval != state.refreshIntervalSeconds
    }

    override fun apply() {
        val state = MarketWatcherSettings.instance.state
        state.symbols = tableModel.getSymbols().toMutableList()

        val newInterval = intervalField.text.trim().toIntOrNull() ?: state.refreshIntervalSeconds
        if (newInterval != state.refreshIntervalSeconds) {
            state.refreshIntervalSeconds = newInterval
            QuoteService.instance.reschedule(newInterval.toLong())
        }
        QuoteService.instance.manualRefresh()
    }

    override fun reset() {
        val state = MarketWatcherSettings.instance.state
        tableModel.load(state.symbols)
        intervalField.text = state.refreshIntervalSeconds.toString()
    }

    override fun disposeUIResources() {
        dataListener?.let { QuoteService.instance.removeListener(it) }
        dataListener = null
        panel = null
    }

    // ── 内部表格模型 ──────────────────────────────────────────────

    private class SymbolTableModel : AbstractTableModel() {
        private val symbols = mutableListOf<String>()

        fun load(list: List<String>) {
            symbols.clear()
            symbols.addAll(list)
            fireTableDataChanged()
        }

        fun add(symbol: String) {
            symbols.add(symbol)
            fireTableRowsInserted(symbols.size - 1, symbols.size - 1)
        }

        fun removeAt(index: Int) {
            symbols.removeAt(index)
            fireTableRowsDeleted(index, index)
        }

        fun moveUp(index: Int) {
            if (index <= 0) return
            val tmp = symbols[index]; symbols[index] = symbols[index - 1]; symbols[index - 1] = tmp
            fireTableRowsUpdated(index - 1, index)
        }

        fun moveDown(index: Int) {
            if (index < 0 || index >= symbols.size - 1) return
            val tmp = symbols[index]; symbols[index] = symbols[index + 1]; symbols[index + 1] = tmp
            fireTableRowsUpdated(index, index + 1)
        }

        fun getSymbols(): List<String> = symbols.toList()
        fun contains(symbol: String): Boolean = symbol in symbols

        override fun getRowCount(): Int = symbols.size
        override fun getColumnCount(): Int = 2
        override fun getColumnName(column: Int): String = if (column == 0) "\u4ee3\u7801" else "\u540d\u79f0"

        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
            val sym = symbols[rowIndex]
            return if (columnIndex == 0) SymbolType.toDisplay(sym)
            else QuoteService.instance.quotes.find { it.symbol == sym }?.name ?: "--"
        }
    }
}
