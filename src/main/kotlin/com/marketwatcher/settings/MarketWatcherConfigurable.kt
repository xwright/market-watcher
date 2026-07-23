package com.marketwatcher.settings

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.JBCheckBox
import com.marketwatcher.action.KeymapBinder
import com.marketwatcher.service.AssetCategory
import com.marketwatcher.service.QuoteData
import com.marketwatcher.service.QuoteService
import com.marketwatcher.service.ValidationResult
import com.marketwatcher.service.WatchItem
import com.marketwatcher.ui.SymbolSearchField
import com.marketwatcher.ui.MarketStatusBarWidget
import com.marketwatcher.ui.VisibilityController
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.awt.*
import java.util.LinkedHashMap
import java.awt.event.AWTEventListener
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import javax.swing.*
import javax.swing.KeyStroke
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.table.AbstractTableModel

/**
 * Settings > Tools > Market Watcher
 *
 * 功能：
 *  - 录入时先选类别（A股/港股/美股/基金(场内)/基金(场外)），再输入代码或搜索
 *  - 三列表格：代码 · 类别 · 名称
 *  - 添加、删除、上移、下移
 *  - 刷新间隔配置
 *  - 导出/导入配置（JSON，格式 "类别:代码"）
 */
class MarketWatcherConfigurable : Configurable {

    private var panel: JPanel? = null
    private val tableModel = SymbolTableModel()
    private lateinit var symbolTable: JTable
    private lateinit var searchField: SymbolSearchField
    private lateinit var intervalField: JBTextField
    private lateinit var scrollChk: JBCheckBox
    private lateinit var scrollField: JBTextField
    // 显示/隐藏快捷键录制
    private lateinit var shortcutLabel: JLabel
    private lateinit var recBtn: JButton
    private var pendingShortcutText: String? = null
    // 录制中的 AWT 监听器（需手动移除，避免泄漏）
    private var recordingListener: AWTEventListener? = null
    // 导入时暂存的「可见性」，随 Apply 一起生效（取消可撤销）
    private var pendingWidgetVisible: Boolean? = null

    private var dataListener: (() -> Unit)? = null
    private var initialized = false

    override fun getDisplayName(): String = "Market Watcher"

    override fun createComponent(): JPanel {
        val settings = MarketWatcherSettings.instance.state

        loadWatchItems()

        symbolTable = JTable(tableModel).apply {
            setShowGrid(false)
            intercellSpacing = Dimension(0, 0)
            rowHeight = 24
            tableHeader.isVisible = true
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
            selectionModel.selectionMode = ListSelectionModel.SINGLE_SELECTION
            preferredScrollableViewportSize = Dimension(460, 200)
            columnModel.getColumn(0).preferredWidth = 140
            columnModel.getColumn(1).preferredWidth = 100
            columnModel.getColumn(2).preferredWidth = 220
        }

        if (!initialized) {
            initialized = true
            dataListener = {
                SwingUtilities.invokeLater {
                    tableModel.refreshNames(QuoteService.instance.quotes)
                }
            }
            dataListener?.let { QuoteService.instance.addListener(it) }
        }

        // 打开设置时立即用当前已有行情回填名称（否则要等下一次自动刷新才显示）
        SwingUtilities.invokeLater {
            tableModel.refreshNames(QuoteService.instance.quotes)
        }

        // 录入区：类别下拉 + 搜索/代码框 + 添加
        searchField = SymbolSearchField { item -> doAdd(item) }

        val addBtn = JButton("添加").apply {
            addActionListener { searchField.takeInput()?.let { doAdd(it) } }
        }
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
            add(JLabel("\u7c7b\u522b/\u4ee3\u7801\uff1a"))
            add(searchField)
            add(addBtn)
            add(removeBtn)
            add(Box.createHorizontalStrut(8))
            add(upBtn)
            add(downBtn)
        }

        intervalField = JBTextField(settings.refreshIntervalSeconds.toString(), 5)

        scrollChk = JBCheckBox("启用状态栏滚动轮播（逐只切换显示）").apply { isSelected = settings.enableScroll }
        scrollField = JBTextField(settings.scrollIntervalSeconds.toString(), 5)
        val scrollRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(scrollChk)
            add(JLabel("切换间隔（秒，1~30）："))
            add(scrollField)
        }
        // 显示/隐藏快捷键录制
        shortcutLabel = JLabel(formatShortcut(settings.toggleShortcut))
        recBtn = JButton("录制快捷键").apply { addActionListener { startShortcutRecording() } }
        val clearBtn = JButton("恢复默认").apply {
            addActionListener {
                // 空串 = 平台默认快捷键（Ctrl+Alt+Shift+M），随 Apply 生效
                pendingShortcutText = ""
                shortcutLabel.text = formatShortcut("")
            }
        }
        val shortcutRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(JLabel("显示/隐藏快捷键："))
            add(shortcutLabel)
            add(recBtn)
            add(clearBtn)
        }
        val intervalRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(JLabel("\u81ea\u52a8\u5237\u65b0\u95f4\u9694\uff08\u79d2\uff0c\u8bbe\u4e3a0\u6216\u8d1f\u6570\u5219\u7eaf\u624b\u52a8\uff09\uff1a"))
            add(intervalField)
        }

        val exportBtn = JButton("\u5bfc\u51fa\u914d\u7f6e").apply { addActionListener { doExport() } }
        val importBtn = JButton("\u5bfc\u5165\u914d\u7f6e").apply { addActionListener { doImport() } }
        val ioRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            add(exportBtn)
            add(importBtn)
        }

        val hint = JLabel(
            "<html><font color='gray' size='2'>" +
                    "\u5148\u9009\u7c7b\u522b\uff0cA\u80a1/\u6e2f\u80a1/\u7f8e\u80a1\u652f\u6301\u4e2d\u6587/\u62fc\u97f3/\u4ee3\u7801\u641c\u7d22\uff1b" +
                    "\u57fa\u91d1\u7c7b\u522b\u8bf7\u76f4\u63a5\u8f93\u5165 6 \u4f4d\u4ee3\u7801\u3002" +
                    "\u683c\u5f0f\uff1ash600519 \u00b7 hk00700 \u00b7 AAPL \u00b7 510300 \u00b7 110022" +
                    "</font></html>"
        )

        panel = JPanel(BorderLayout(0, 6)).apply {
            border = BorderFactory.createEmptyBorder(10, 10, 10, 10)
            add(topHint, BorderLayout.NORTH)
            add(JBScrollPane(symbolTable), BorderLayout.CENTER)
            add(JPanel(BorderLayout(0, 6)).apply {
                add(inputRow, BorderLayout.NORTH)
                add(JPanel(GridLayout(5, 1, 0, 4)).apply {
                    add(intervalRow)
                    add(scrollRow)
                    add(shortcutRow)
                    add(ioRow)
                    add(hint)
                }, BorderLayout.CENTER)
            }, BorderLayout.SOUTH)
        }
        return panel!!
    }

    /** 加载自选列表到表格：自动剔除已下架的美股类别，并提示用户。
     *  关键：表格直接以「生效列表」(liveItems) 为唯一真相源渲染，
     *  不再用持久化 state 去覆盖它——否则会丢失上次未点 Apply 的添加
     *  （表现为「先加基金→关闭设置→再加 A股/港股→基金 tab 消失」）。 */
    private fun loadWatchItems() {
        // 生效列表为空时（极少见：浮窗尚未 install）回退到持久化配置，避免表格空白
        val live = QuoteService.instance.liveItems()
        val source = if (live.isEmpty()) MarketWatcherSettings.instance.getWatchItems() else live
        val us = source.filter { it.category == AssetCategory.US_STOCK }
        val effective = if (us.isNotEmpty()) {
            notify("已自动隐藏 ${us.size} 个「美股」条目（该分类已下架），点 Apply 可彻底删除")
            source.filter { it.category != AssetCategory.US_STOCK }
        } else {
            source
        }
        tableModel.load(effective)
    }

    // ── 添加标的 ─────────────────────────────────────────────────

    private fun doAdd(item: WatchItem) {
        if (item.code.isBlank()) return
        if (tableModel.contains(item)) { searchField.selectAll(); return }

        searchField.setEnabled(false)
        searchField.setText("验证中...")
        ApplicationManager.getApplication().executeOnPooledThread {
            // 任何异常（依赖缺失 / 网络故障 / 反序列化失败等）都转为 Invalid，
            // 避免后台线程崩溃后 SwingUtilities.invokeLater 永不执行、输入框永久卡在「验证中」。
            val res: ValidationResult = try {
                QuoteService.instance.validateSymbol(item)
            } catch (e: Throwable) {
                ValidationResult.Invalid("校验失败：${e.message ?: e.javaClass.simpleName}")
            }
            SwingUtilities.invokeLater {
                searchField.setEnabled(true)
                when (res) {
                    is ValidationResult.Valid -> {
                        searchField.setText("")
                        tableModel.add(res.item)
                        symbolTable.setRowSelectionInterval(tableModel.rowCount - 1, tableModel.rowCount - 1)
                        // 实时同步生效列表并立即抓取：添加后无需点 Apply 浮窗即出现对应分类
                        QuoteService.instance.setItems(tableModel.getItems())
                        runCatching { QuoteService.instance.manualRefresh() }
                    }
                    is ValidationResult.Invalid -> {
                        searchField.setText("")
                        notify("添加失败：${res.reason}", isError = true)
                    }
                }
            }
        }
    }

    // ── 显示/隐藏快捷键录制 ──────────────────────────────────────

    /** 进入录制：用一次性 AWT 全局监听器捕获下一个组合键 */
    private fun startShortcutRecording() {
        // 先移除上一次可能残留的监听器，避免叠加 / 泄漏
        removeRecordingListener()
        recBtn.text = "请按下组合键..."
        shortcutLabel.text = "（录制中，需带 Ctrl / Alt / Shift，Esc 取消）"
        val listener = AWTEventListener { ev ->
            if (ev !is KeyEvent || ev.id != KeyEvent.KEY_PRESSED) return@AWTEventListener
            // Esc：取消录制并移除监听器
            if (ev.keyCode == KeyEvent.VK_ESCAPE) {
                cancelRecording()
                return@AWTEventListener
            }
            // 纯修饰键（Ctrl/Alt/Shift/Meta/AltGr）按下时只等待，不结束录制，
            // 否则会把修饰键自身当完整按键（如 KeyStroke.toString 渲染成 "Ctrl+Ctrl"）并提前结束。
            if (isModifierKey(ev.keyCode)) return@AWTEventListener
            val hasMod = (ev.modifiersEx and (InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK
                    or InputEvent.SHIFT_DOWN_MASK or InputEvent.META_DOWN_MASK)) != 0
            if (!hasMod) {
                shortcutLabel.text = "需带 Ctrl / Alt / Shift，请重按"
                return@AWTEventListener
            }
            val ks = KeyStroke.getKeyStroke(ev.keyCode, ev.modifiersEx) ?: return@AWTEventListener
            pendingShortcutText = ks.toString()
            shortcutLabel.text = formatShortcut(pendingShortcutText)
            cancelRecording()
        }
        recordingListener = listener
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.KEY_EVENT_MASK)
    }

    /** 结束录制：恢复按钮文字并移除全局监听器 */
    private fun cancelRecording() {
        removeRecordingListener()
        recBtn.text = "录制快捷键"
    }

    /** 移除录制中的 AWT 监听器（防泄漏） */
    private fun removeRecordingListener() {
        recordingListener?.let { Toolkit.getDefaultToolkit().removeAWTEventListener(it) }
        recordingListener = null
    }

    /** 是否为纯修饰键（这些键单独按下不应作为组合键的“主键”被记录） */
    private fun isModifierKey(code: Int): Boolean = when (code) {
        KeyEvent.VK_CONTROL, KeyEvent.VK_ALT, KeyEvent.VK_SHIFT,
        KeyEvent.VK_META, KeyEvent.VK_ALT_GRAPH -> true
        else -> false
    }

    /** 把 KeyStroke 字符串（如 "control alt shift M"）转成人类可读 "Ctrl+Alt+Shift+M" */
    private fun formatShortcut(text: String?): String {
        if (text.isNullOrBlank()) return "（默认 Ctrl+Alt+Shift+M）"
        return text.split(" ").joinToString("+") {
            when (it.lowercase()) {
                "control", "ctrl" -> "Ctrl"
                "alt" -> "Alt"
                "shift" -> "Shift"
                "meta" -> "Meta"
                "altgraph" -> "AltGr"
                "pressed" -> ""
                else -> it.uppercase()
            }
        }.replace("++", "+").trim('+')
    }

    // ── 导出配置 ─────────────────────────────────────────────────

    private fun doExport() {
        val settings = MarketWatcherSettings.instance.state
        val gson = GsonBuilder().setPrettyPrinting().create()
        val map = LinkedHashMap<String, Any>().apply {
            put("items", MarketWatcherSettings.instance.getWatchItems().map { "${it.category.name}:${it.symbol}" })
            put("refreshIntervalSeconds", settings.refreshIntervalSeconds)
            put("enableScroll", settings.enableScroll)
            put("scrollIntervalSeconds", settings.scrollIntervalSeconds)
            put("widgetVisible", settings.widgetVisible)
            put("toggleShortcut", settings.toggleShortcut)
        }
        val json = gson.toJson(map)
        val chooser = JFileChooser().apply {
            dialogTitle = "导出配置"
            selectedFile = File("market-watcher-config.json")
            fileFilter = FileNameExtensionFilter("JSON 配置文件", "json")
        }
        if (chooser.showSaveDialog(panel) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile.writeText(json, Charsets.UTF_8)
            notify("导出成功：${chooser.selectedFile.absolutePath}")
        }
    }

    // ── 导入配置 ─────────────────────────────────────────────────

    private fun doImport() {
        val chooser = JFileChooser().apply {
            dialogTitle = "导入配置"
            fileFilter = FileNameExtensionFilter("JSON 配置文件", "json")
        }
        if (chooser.showOpenDialog(panel) != JFileChooser.APPROVE_OPTION) return
        try {
            val text = chooser.selectedFile.readText(Charsets.UTF_8)
            val cfg = parseConfig(text) ?: run {
                notify("导入失败：JSON 解析错误", isError = true)
                return
            }
            if (cfg.items.isEmpty()) {
                notify("导入失败：未找到有效的 items 列表", isError = true)
                return
            }
            // 列表立即载入表格（等 Apply 才持久化）；同时让浮窗分类/行情立即反映导入项
            val us = cfg.items.filter { it.category == AssetCategory.US_STOCK }
            val effective = if (us.isNotEmpty()) {
                notify("已自动隐藏 ${us.size} 个「美股」条目（该分类已下架），点 Apply 可彻底删除")
                cfg.items.filter { it.category != AssetCategory.US_STOCK }
            } else cfg.items
            tableModel.load(effective)
            QuoteService.instance.setItems(effective)
            cfg.refreshIntervalSeconds?.let { intervalField.text = it.toString() }
            cfg.enableScroll?.let { scrollChk.isSelected = it }
            cfg.scrollIntervalSeconds?.let { scrollField.text = it.toString() }
            cfg.widgetVisible?.let { pendingWidgetVisible = it }
            cfg.toggleShortcut?.let { sc -> pendingShortcutText = sc; shortcutLabel.text = formatShortcut(sc) }
            notify("导入成功：已加载 ${cfg.items.size} 个标的，点 Apply 使列表与可见性/快捷键生效")
        } catch (e: Exception) {
            notify("导入失败：${e.message}", isError = true)
        }
    }

    /** 解析 "类别:代码" 字符串 */
    private fun parseItem(s: String): WatchItem? {
        val idx = s.indexOf(':')
        if (idx <= 0 || idx >= s.length - 1) return null
        val catName = s.substring(0, idx)
        val code = s.substring(idx + 1)
        val cat = runCatching { AssetCategory.valueOf(catName) }.getOrNull() ?: return null
        return WatchItem(code, cat)
    }

    // ── 导入配置的数据结构（字段均可空，缺省则用当前值） ──────────

    private data class ConfigData(
        val items: List<WatchItem>,
        val refreshIntervalSeconds: Int?,
        val enableScroll: Boolean?,
        val scrollIntervalSeconds: Int?,
        val widgetVisible: Boolean?,
        val toggleShortcut: String?
    )

    /** 用 Gson 解析导入的 JSON（容错：缺字段/类型不符时返回 null） */
    private fun parseConfig(text: String): ConfigData? {
        return runCatching {
            val obj = JsonParser.parseString(text).asJsonObject
            val items = obj.get("items")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { it.takeIf { it.isJsonPrimitive }?.asString }
                ?.mapNotNull { parseItem(it) } ?: emptyList()
            ConfigData(
                items = items,
                refreshIntervalSeconds = obj.optInt("refreshIntervalSeconds"),
                enableScroll = obj.optBool("enableScroll"),
                scrollIntervalSeconds = obj.optInt("scrollIntervalSeconds"),
                widgetVisible = obj.optBool("widgetVisible"),
                toggleShortcut = obj.optString("toggleShortcut")
            )
        }.getOrNull()
    }

    private fun JsonObject.optInt(key: String): Int? {
        val e = get(key) ?: return null
        return if (e.isJsonNull) null else e.asInt
    }

    private fun JsonObject.optBool(key: String): Boolean? {
        val e = get(key) ?: return null
        return if (e.isJsonNull) null else e.asBoolean
    }

    private fun JsonObject.optString(key: String): String? {
        val e = get(key) ?: return null
        return if (e.isJsonNull) null else e.asString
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
        // 比较时忽略已下架的美股条目（它们会在 Apply 时被剔除，不应算作「已修改」）
        val tableItems = tableModel.getItems()
        val stateItems = MarketWatcherSettings.instance.getWatchItems().filter { it.category != AssetCategory.US_STOCK }
        val currentInterval = intervalField.text.trim().toIntOrNull() ?: state.refreshIntervalSeconds
        val currentScroll = scrollChk.isSelected
        val currentScrollInt = scrollField.text.trim().toIntOrNull() ?: state.scrollIntervalSeconds
        return tableItems != stateItems ||
                currentInterval != state.refreshIntervalSeconds ||
                currentScroll != state.enableScroll ||
                currentScrollInt != state.scrollIntervalSeconds ||
                pendingShortcutText != null ||
                pendingWidgetVisible != null
    }

    override fun apply() {
        val state = MarketWatcherSettings.instance.state
        MarketWatcherSettings.instance.setWatchItems(tableModel.getItems())
        // 同步生效列表，浮窗分类 tab / 抓取立即以最新配置为准
        QuoteService.instance.setItems(tableModel.getItems())

        val newInterval = intervalField.text.trim().toIntOrNull() ?: state.refreshIntervalSeconds
        if (newInterval != state.refreshIntervalSeconds) {
            state.refreshIntervalSeconds = newInterval
            QuoteService.instance.reschedule(newInterval.toLong())
        }
        intervalField.text = state.refreshIntervalSeconds.toString()

        val newScroll = scrollChk.isSelected
        val newScrollInt = scrollField.text.trim().toIntOrNull()?.coerceIn(1, 30) ?: state.scrollIntervalSeconds
        if (newScroll != state.enableScroll || newScrollInt != state.scrollIntervalSeconds) {
            state.enableScroll = newScroll
            state.scrollIntervalSeconds = newScrollInt
            MarketStatusBarWidget.instance?.restartScroll()
        }
        // 同步文本框为 coerce 后的值，避免 isModified 在 Apply 后仍为真
        scrollField.text = state.scrollIntervalSeconds.toString()

        // 导入暂存的可见性：随 Apply 一起生效（取消可撤销）
        if (pendingWidgetVisible != null) {
            val wv = pendingWidgetVisible!!
            state.widgetVisible = wv
            if (wv) VisibilityController.show() else VisibilityController.hide()
            pendingWidgetVisible = null
        }
        // 显示/隐藏快捷键：录制后重新绑定 keymap
        if (pendingShortcutText != null) {
            state.toggleShortcut = pendingShortcutText!!
            KeymapBinder.bind(pendingShortcutText)
            pendingShortcutText = null
        }
        QuoteService.instance.manualRefresh()
    }

    override fun reset() {
        val state = MarketWatcherSettings.instance.state
        // 同样剔除已下架的美股条目，保持与打开时一致的视图
        val items = MarketWatcherSettings.instance.getWatchItems().filter { it.category != AssetCategory.US_STOCK }
        tableModel.load(items)
        // 撤销未应用的修改：生效列表回退到已持久化的配置
        QuoteService.instance.setItems(items)
        intervalField.text = state.refreshIntervalSeconds.toString()
        scrollChk.isSelected = state.enableScroll
        scrollField.text = state.scrollIntervalSeconds.toString()
        pendingShortcutText = null
        pendingWidgetVisible = null
        shortcutLabel.text = formatShortcut(state.toggleShortcut)
    }

    override fun disposeUIResources() {
        removeRecordingListener()
        dataListener?.let { QuoteService.instance.removeListener(it) }
        dataListener = null
        initialized = false
        panel = null
    }

    // ── 内部表格模型 ──────────────────────────────────────────────

    private class SymbolTableModel : AbstractTableModel() {
        private val items = mutableListOf<WatchItem>()
        // 名称缓存：避免每行渲染时在 EDT 上线性扫描全部行情
        private var nameMap: Map<String, String> = emptyMap()

        fun load(list: List<WatchItem>) {
            items.clear()
            items.addAll(list)
            fireTableDataChanged()
        }

        fun add(item: WatchItem) {
            items.add(item)
            fireTableRowsInserted(items.size - 1, items.size - 1)
        }

        fun removeAt(index: Int) {
            items.removeAt(index)
            fireTableRowsDeleted(index, index)
        }

        fun moveUp(index: Int) {
            if (index <= 0) return
            val tmp = items[index]; items[index] = items[index - 1]; items[index - 1] = tmp
            fireTableRowsUpdated(index - 1, index)
        }

        fun moveDown(index: Int) {
            if (index < 0 || index >= items.size - 1) return
            val tmp = items[index]; items[index] = items[index + 1]; items[index + 1] = tmp
            fireTableRowsUpdated(index, index + 1)
        }

        fun getItems(): List<WatchItem> = items.toList()
        fun contains(item: WatchItem): Boolean = items.any { it.symbol == item.symbol }

        override fun getRowCount(): Int = items.size
        override fun getColumnCount(): Int = 3
        override fun getColumnName(column: Int): String =
            if (column == 0) "\u4ee3\u7801" else if (column == 1) "\u7c7b\u522b" else "\u540d\u79f0"

        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
            val item = items[rowIndex]
            return when (columnIndex) {
                0 -> item.symbol
                1 -> item.category.label
                else -> nameMap[item.symbol] ?: "--"
            }
        }

        /** 用最新行情重建名称缓存（行情刷新回调时调用，单次 fireTableDataChanged） */
        fun refreshNames(quotes: List<QuoteData>) {
            nameMap = quotes.associate {
                it.symbol to (if (it.failed || it.name.isBlank()) it.symbol else it.name)
            }
            fireTableDataChanged()
        }
    }
}
