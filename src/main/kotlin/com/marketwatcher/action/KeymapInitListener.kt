package com.marketwatcher.action

import com.intellij.ide.AppLifecycleListener
import com.marketwatcher.settings.MarketWatcherSettings

/**
 * 应用启动完成后，按已保存的设置把显示/隐藏快捷键绑定到 keymap。
 * 若用户未自定义（toggleShortcut 为空），则使用默认键 Ctrl+Alt+Shift+M。
 */
class KeymapInitListener : AppLifecycleListener {
    override fun appStarted() {
        KeymapBinder.bind(MarketWatcherSettings.instance.state.toggleShortcut)
    }
}
