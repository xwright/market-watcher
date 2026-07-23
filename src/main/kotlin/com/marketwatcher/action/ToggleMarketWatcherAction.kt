package com.marketwatcher.action

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.marketwatcher.ui.VisibilityController

/**
 * 一键显示/隐藏状态栏 Widget（防偷看）。
 * 在 IDEA 的 Keymap 中显示为 "Toggle Market Watcher Visibility"，
 * 默认快捷键 Ctrl+Alt+Shift+M，可在 Market Watcher 设置页重新录制。
 */
class ToggleMarketWatcherAction : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        VisibilityController.toggle()
    }

    override fun update(e: AnActionEvent) {
        val visible = VisibilityController.isVisible()
        e.presentation.text = if (visible) "Hide Market Watcher" else "Show Market Watcher"
        e.presentation.description = if (visible) "从状态栏隐藏行情（防偷看）" else "在状态栏显示行情"
    }

    companion object {
        const val ACTION_ID = "marketwatcher.ToggleVisibility"
    }
}
