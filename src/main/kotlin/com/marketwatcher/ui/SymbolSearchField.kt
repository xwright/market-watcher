package com.marketwatcher.ui

import com.marketwatcher.service.AssetCategory
import com.marketwatcher.service.WatchItem
import com.intellij.ui.components.JBTextField
import java.awt.*
import java.awt.event.*
import javax.swing.*

/**
 * 类别下拉 + 代码输入框（普通文本框，非下拉样式）。
 *
 * - 左侧下拉选择类别（A股 / 港股 / 基金(场内) / 基金(场外)）
 * - 右侧为普通文本输入框，直接录入标的代码（如 sh600519 / hk00700 / 023875）
 * - 回车或点“添加”按钮，回调 onAdd(WatchItem)
 */
class SymbolSearchField(
    private val onAdd: (WatchItem) -> Unit
) : JPanel(BorderLayout()) {

    private val categoryCombo: JComboBox<AssetCategory>
    private val textField: JBTextField

    init {
        categoryCombo = JComboBox(
            AssetCategory.values().filter { it != AssetCategory.US_STOCK }.toTypedArray()
        ).apply {
            renderer = object : ListCellRenderer<AssetCategory> {
                private val label = JLabel().apply {
                    border = BorderFactory.createEmptyBorder(2, 4, 2, 4)
                    font = Font(Font.MONOSPACED, Font.PLAIN, 12)
                }
                override fun getListCellRendererComponent(
                    list: JList<out AssetCategory>, value: AssetCategory?,
                    index: Int, isSelected: Boolean, hasFocus: Boolean
                ): Component {
                    label.text = value?.label ?: ""
                    label.background = if (isSelected) list.selectionBackground else list.background
                    label.foreground = if (isSelected) list.selectionForeground else list.foreground
                    label.isOpaque = isSelected
                    return label
                }
            }
            preferredSize = Dimension(110, 22)
            addActionListener { onCategoryChanged() }
        }

        textField = JBTextField().apply {
            preferredSize = Dimension(280, 22)
            addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    if (e.keyCode == KeyEvent.VK_ENTER) {
                        e.consume()
                        takeInput()?.let { onAdd(it) }
                    }
                }
            })
        }

        add(categoryCombo, BorderLayout.WEST)
        add(textField, BorderLayout.CENTER)
    }

    private val selectedCategory: AssetCategory
        get() = categoryCombo.selectedItem as? AssetCategory ?: AssetCategory.A_SHARE

    /** 取当前输入对应的 WatchItem（输入框文本即代码） */
    fun takeInput(): WatchItem? {
        val code = textField.text.trim()
        if (code.isBlank()) return null
        return WatchItem(code, selectedCategory)
    }

    val text: String get() = textField.text.trim()

    fun setText(text: String) {
        textField.text = text
    }

    override fun setEnabled(enabled: Boolean) {
        textField.isEnabled = enabled
        categoryCombo.isEnabled = enabled
    }

    fun selectAll() = textField.selectAll()

    fun requestFieldFocus() = textField.requestFocusInWindow()

    private fun onCategoryChanged() {
        textField.text = ""
    }
}
