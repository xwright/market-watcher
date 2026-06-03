package com.marketwatcher.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/**
 * 插件全局配置，持久化到 IDE 配置目录（market-watcher.xml）
 */
@State(
    name = "MarketWatcherSettings",
    storages = [Storage("market-watcher.xml")]
)
@Service(Service.Level.APP)
class MarketWatcherSettings : PersistentStateComponent<MarketWatcherSettings.State> {

    data class State(
        /** 自选标的列表，如 ["sh600519","AAPL","hk00700","110022"] */
        var symbols: MutableList<String> = mutableListOf(
            "sh000001",   // 上证指数（默认示例）
            "sz399001",   // 深证成指
        ),
        /** 自动刷新间隔（秒），默认 30 */
        var refreshIntervalSeconds: Int = 30
    )

    private var _state = State()

    override fun getState(): State = _state

    override fun loadState(state: State) {
        _state = state
    }

    companion object {
        val instance: MarketWatcherSettings
            get() = ApplicationManager.getApplication().getService(MarketWatcherSettings::class.java)
    }
}
