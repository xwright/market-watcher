package com.marketwatcher.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory

/**
 * 注册状态栏 Widget 工厂
 */
class MarketStatusBarWidgetFactory : StatusBarWidgetFactory {

    override fun getId(): String = MarketStatusBarWidget.WIDGET_ID

    override fun getDisplayName(): String = "Market Watcher"

    override fun isAvailable(project: Project): Boolean = true

    override fun createWidget(project: Project): StatusBarWidget = MarketStatusBarWidget()

    override fun disposeWidget(widget: StatusBarWidget) = widget.dispose()

    override fun canBeEnabledOn(statusBar: StatusBar): Boolean = true
}
