package com.marketwatcher.ui

import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.ex.WindowManagerEx
import com.marketwatcher.settings.MarketWatcherSettings

/**
 * 控制状态栏 Widget 的物理显示/隐藏（防偷看）：
 *  - 隐藏：从所有打开的 Project 窗口的 StatusBar 上 removeWidget，状态栏不留空位；
 *  - 显示：为每个窗口 createWidget 并 addWidget（anchor="last"，挂在右侧）；
 *  - 隐藏状态持久化到 settings（widgetVisible），重启 IDE 后保持。
 */
object VisibilityController {

    private val WIDGET_ID = MarketStatusBarWidget.WIDGET_ID

    /** 当前是否可见（读持久化状态） */
    fun isVisible(): Boolean = MarketWatcherSettings.instance.state.widgetVisible

    /** 切换显示/隐藏 */
    fun toggle() {
        if (isVisible()) hide() else show()
    }

    /** 物理隐藏：从所有窗口状态栏移除 Widget */
    fun hide() {
        MarketWatcherSettings.instance.state.widgetVisible = false
        for (project in ProjectManager.getInstance().openProjects) {
            WindowManagerEx.getInstanceEx().getStatusBar(project)?.removeWidget(WIDGET_ID)
        }
    }

    /** 物理显示：为每个窗口重新创建并挂载 Widget */
    @Suppress("DEPRECATION")
    fun show() {
        MarketWatcherSettings.instance.state.widgetVisible = true
        val factory = MarketStatusBarWidgetFactory()
        for (project in ProjectManager.getInstance().openProjects) {
            val statusBar = WindowManagerEx.getInstanceEx().getStatusBar(project) ?: continue
            if (statusBar.getWidget(WIDGET_ID) == null) {
                statusBar.addWidget(factory.createWidget(project))
            }
        }
    }

    /**
     * 应用启动时的初始可见性：若上次隐藏，则把已自动安装的 Widget 再移掉。
     * 由 MarketStatusBarWidget.install 末尾调用（它拿得到自己的 statusBar）。
     */
    fun applyInitialVisibility(statusBar: com.intellij.openapi.wm.StatusBar) {
        if (!MarketWatcherSettings.instance.state.widgetVisible) {
            statusBar.removeWidget(WIDGET_ID)
        }
    }
}
