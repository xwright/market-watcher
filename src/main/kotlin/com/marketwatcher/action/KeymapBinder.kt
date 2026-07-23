package com.marketwatcher.action

import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.keymap.ex.KeymapManagerEx
import com.marketwatcher.settings.MarketWatcherSettings
import javax.swing.KeyStroke

/**
 * 把自定义快捷键动态绑定到 [ToggleMarketWatcherAction]。
 * - 绑定前先移除该 action 上「所有已绑定的」快捷键（含上个会话绑的自定义键），避免叠加 / 残留；
 * - shortcutText 为空时使用默认键 Ctrl+Alt+Shift+M；
 * 复用 IDEA 原生 keymap，冲突由平台提示，用户也可在 Keymap 设置里改。
 */
object KeymapBinder {

    const val DEFAULT_SHORTCUT = "control alt shift M"

    fun bind(shortcutText: String?) {
        val keymap = KeymapManagerEx.getInstanceEx().activeKeymap
        val actionId = ToggleMarketWatcherAction.ACTION_ID

        // 1) 移除该 action 上所有已有快捷键（跨会话也能清干净，保证「恢复默认」真正生效）
        keymap.getShortcuts(actionId).forEach { sc ->
            runCatching { keymap.removeShortcut(actionId, sc) }
        }

        // 2) 计算本次要绑的键（空串 → 默认键）
        val text = shortcutText?.takeIf { it.isNotBlank() } ?: DEFAULT_SHORTCUT
        val keyStroke = KeyStroke.getKeyStroke(text) ?: return

        // 3) 绑定新键
        runCatching { keymap.addShortcut(actionId, KeyboardShortcut(keyStroke, null)) }
    }
}
