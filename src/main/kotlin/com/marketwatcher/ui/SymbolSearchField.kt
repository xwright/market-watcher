package com.marketwatcher.ui

import com.marketwatcher.service.SuggestItem
import java.awt.*
import java.awt.event.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.plaf.basic.BasicComboBoxEditor

/**
 * 带智能搜索下拉的输入框
 *
 * - 输入时 300ms 防抖，后台搜索东财 suggest API
 * - 下拉显示 "代码 [类型] — 名称" 格式
 * - 选中后填入 symbol（带前缀的代码）
 * - 回车或点击"添加"按钮触发 onAdd 回调
 */
class SymbolSearchField(
    private val onAdd: (String) -> Unit
) : JPanel(BorderLayout()) {

    companion object {
        private const val DEBOUNCE_MS = 300L
    }

    private val comboBox: JComboBox<SuggestItem>
    private val editorField: JTextField
    private val searchTimer = Timer(DEBOUNCE_MS.toInt(), null)
    private var lastKeyword = ""
    private var handledByKeyListener = false  // 防止回车与 actionListener 双触发

    init {
        // ── ComboBox ─────────────────────────────────────────────
        val model = DefaultComboBoxModel<SuggestItem>()
        comboBox = JComboBox(model).apply {
            isEditable = true
            prototypeDisplayValue = SuggestItem("sh600519", "sh600519", "贵州茅台", "沪A")
            renderer = SuggestRenderer()
            preferredSize = Dimension(320, 22)
            // 自定义编辑器：选中 SuggestItem 时只显示 symbol，不要 toString()
            editor = SuggestEditor()
        }

        // 获取内部编辑器 TextField（来自自定义 SuggestEditor）
        editorField = (comboBox.editor.editorComponent as JTextField).apply {
            document.addDocumentListener(object : DocumentListener {
                override fun insertUpdate(e: DocumentEvent) = onTextChanged()
                override fun removeUpdate(e: DocumentEvent) = onTextChanged()
                override fun changedUpdate(e: DocumentEvent) = onTextChanged()
            })
            addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    if (e.keyCode == KeyEvent.VK_ENTER) {
                        e.consume()
                        commitSelection()
                        handledByKeyListener = true  // 标记已处理，防止 actionListener 重复触发
                        onAdd(text.trim())
                    }
                }
            })
        }

        // 搜索定时器（防抖）
        searchTimer.isRepeats = false
        searchTimer.addActionListener { doSearch() }

        // 选中下拉项时直接添加（点击即添加，无需再点"添加"按钮）
        comboBox.addActionListener { _ ->
            if (handledByKeyListener) {
                handledByKeyListener = false
                return@addActionListener
            }
            val selected = comboBox.selectedItem
            if (selected is SuggestItem) {
                val symbol = selected.symbol
                hidePopup()
                comboBox.model = DefaultComboBoxModel<SuggestItem>()
                editorField.text = ""
                lastKeyword = ""
                onAdd(symbol)
            }
        }

        add(comboBox, BorderLayout.CENTER)
    }

    val text: String get() = editorField.text.trim()

    fun setText(text: String) {
        editorField.text = text
        comboBox.model = DefaultComboBoxModel<SuggestItem>()
    }

    override fun setEnabled(enabled: Boolean) {
        editorField.isEnabled = enabled
    }

    fun selectAll() = editorField.selectAll()

    fun requestFieldFocus() = editorField.requestFocusInWindow()

    // ── 内部逻辑 ─────────────────────────────────────────────────

    private fun onTextChanged() {
        if (!editorField.isEnabled) return  // 验证中，不触发搜索
        // 停止之前的定时器
        searchTimer.stop()
        val keyword = editorField.text.trim()
        if (keyword.isBlank()) {
            hidePopup()
            return
        }
        searchTimer.start()
    }

    private fun doSearch() {
        val keyword = editorField.text.trim()
        if (keyword == lastKeyword) return
        lastKeyword = keyword

        // 后台搜索
        Thread {
            val results = com.marketwatcher.service.SymbolSearchService.instance.search(keyword)
            SwingUtilities.invokeLater {
                // 如果输入框内容已变，忽略本次结果
                if (editorField.text.trim() == keyword) {
                    updateDropdown(results)
                }
            }
        }.start()
    }

    private fun updateDropdown(results: List<SuggestItem>) {
        if (results.isEmpty()) {
            hidePopup()
            return
        }

        val model = DefaultComboBoxModel<SuggestItem>(results.toTypedArray())
        comboBox.model = model
        comboBox.selectedItem = null
        editorField.text = lastKeyword

        // 显示下拉
        showPopup()
    }

    private fun showPopup() {
        if (!comboBox.isShowing) return
        comboBox.setPopupVisible(true)
    }

    private fun hidePopup() {
        comboBox.setPopupVisible(false)
    }

    private fun commitSelection() {
        // 如果下拉中有选中项，确保使用其 symbol
        val selected = comboBox.selectedItem
        if (selected is SuggestItem) {
            editorField.text = selected.symbol
            lastKeyword = selected.symbol
        }
        hidePopup()
        comboBox.model = DefaultComboBoxModel<SuggestItem>()
    }

    // ── 自定义编辑器：选中后只显示 symbol，不显示 toString() ─────────

    private class SuggestEditor : BasicComboBoxEditor() {
        override fun setItem(anObject: Any?) {
            if (anObject is SuggestItem) {
                editor.text = anObject.symbol
            } else {
                super.setItem(anObject)
            }
        }
    }

    // ── 自定义渲染器 ─────────────────────────────────────────────

    private class SuggestRenderer : ListCellRenderer<SuggestItem> {
        private val label = JLabel().apply {
            border = BorderFactory.createEmptyBorder(2, 6, 2, 6)
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        }

        override fun getListCellRendererComponent(
            list: JList<out SuggestItem>,
            value: SuggestItem?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean
        ): Component {
            if (value == null) {
                label.text = " "
                return label
            }
            // 格式：sh600519 [沪A] — 贵州茅台
            label.text = "${value.symbol} [${value.typeName}]  \u2014  ${value.name}"
            label.isEnabled = true

            if (isSelected) {
                label.background = list.selectionBackground
                label.foreground = list.selectionForeground
                label.isOpaque = true
            } else {
                label.background = list.background
                label.foreground = list.foreground
                label.isOpaque = false
            }
            return label
        }
    }
}
