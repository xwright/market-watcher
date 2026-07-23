package com.marketwatcher.settings

import com.intellij.openapi.application.ApplicationManager
import com.marketwatcher.service.WatchItem
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/**
 * 插件全局配置，持久化到 IDE 配置目录（market-watcher-state.xml）
 *
 * 注意：存储文件名已从旧的 market-watcher.xml 改为 market-watcher-state.xml。
 * 旧版插件在部分 IDE（如 PhpStorm）写入过结构不兼容的 market-watcher.xml，
 * 直接读取会反序列化失败、拖垮整个插件加载、导致无法抓行情。改名后旧文件自动成为孤儿、
 * 永不被读取，相当于「重置配置」，彻底规避该崩溃。
 */
@State(
    name = "MarketWatcherSettings",
    storages = [Storage("market-watcher-state.xml")]
)
@Service(Service.Level.APP)
class MarketWatcherSettings : PersistentStateComponent<MarketWatcherSettings.State> {

    data class State(
        /**
         * 自选标的，以「CATEGORY:CODE」字符串持久化（与导出格式一致）。
         * 不直接存 WatchItem 对象，从而与 WatchItem 的构造签名完全解耦——
         * 即使将来 WatchItem 字段/构造变化，旧配置也能安全解析（坏条目被跳过），不会崩。
         */
        var watchItems: MutableList<String> = mutableListOf(),
        /** 自动刷新间隔（秒），默认 30 */
        var refreshIntervalSeconds: Int = 30,
        /** 状态栏是否启用滚动轮播（逐只切换显示），默认关闭 */
        var enableScroll: Boolean = false,
        /** 滚动轮播切换间隔（秒），默认 3，范围 1~30 */
        var scrollIntervalSeconds: Int = 3,
        /** 状态栏 Widget 是否可见（防偷看：隐藏后从状态栏物理移除），默认显示 */
        var widgetVisible: Boolean = true,
        /** 自定义显示/隐藏快捷键文本（KeyStroke 字符串，空则用默认 Ctrl+Alt+Shift+M） */
        var toggleShortcut: String = ""
    )

    private var _state = State()

    override fun getState(): State = _state

    override fun loadState(state: State) {
        // 防御：即便个别字段反序列化异常，也回退到默认 State，避免整个插件因配置损坏而加载失败
        _state = try {
            state.apply { if (watchItems == null) watchItems = mutableListOf() }
        } catch (e: Exception) {
            State()
        }
    }

    /** 读取为 WatchItem 列表（解析失败的旧/损坏条目自动跳过） */
    fun getWatchItems(): List<WatchItem> = _state.watchItems.mapNotNull { WatchItem.parseStored(it) }

    /** 写回 WatchItem 列表为「CATEGORY:CODE」字符串 */
    fun setWatchItems(items: List<WatchItem>) {
        _state.watchItems = items.map { "${it.category.name}:${it.code}" }.toMutableList()
    }

    companion object {
        val instance: MarketWatcherSettings
            get() = ApplicationManager.getApplication().getService(MarketWatcherSettings::class.java)
    }
}
