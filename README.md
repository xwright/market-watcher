# Market Watcher

一款 JetBrains IDE 插件，在状态栏实时盯盘，支持 A 股、港股、场内/场外基金。


## IDEA中效果


## 功能特性

- **状态栏实时行情** — 置顶标的涨跌幅常驻 IDE 右下角状态栏
- **智能搜索添加** — 支持中文、拼音、代码搜索，带下拉联想（数据来源：东方财富）；录入时先选类别（A股/港股/基金场内/基金场外），类型固化不混淆
- **点击查看详情** — 弹出浮窗展示所有标的价格/涨跌幅，点击名称跳转东方财富详情页
- **手动/自动刷新** — 可配置自动刷新间隔，也可设为纯手动模式（`0` 或负数）节省性能
- **排序管理** — 支持上移/下移调整顺序，第一行即为状态栏置顶显示
- **导入/导出** — 配置支持 JSON 格式导出与导入

## 支持的标的类型

| 类型 | 代码格式 | 数据源 | 示例 |
|------|----------|--------|------|
| A 股 | `sh600519` / `sz000001` | 新浪财经 | 贵州茅台、平安银行 |
| 港股 | `hk00700` | 新浪财经 | 腾讯控股 |
| 基金(场内) | `510300` / `159915` | 新浪财经（ETF 实时价） | 沪深300ETF、创业板ETF |
| 基金(场外) | `110022` / `005827` | 本地估算（前十大 A 股持仓加权） | 易方达消费、广发医疗 |

> **美股分类已下架**：旧配置中遗留的「美股」条目会在打开设置页时自动隐藏，点 Apply 即可彻底移除（枚举常量仅保留用于兼容旧配置的平滑迁移）。

## IDEA 中效果

![设置页](static/demo1.png)

> 设置页（`File > Settings > Tools > Market Watcher`）：添加 / 管理自选标的、配置刷新间隔与滚动轮播、导入导出配置。

![状态栏效果](static/demo2.png)

> IDE 右下角状态栏：实时行情常驻，右侧 `↻` 手动刷新、`⚙` 打开设置；点击行情数据区域弹出详情浮窗。

## 安装

### 从源码构建

```bash
# 环境要求：JDK 21 + Gradle 8.12+
./gradlew buildPlugin
```

构建产物：`build/distributions/market-watcher-1.0.0.zip`

### 安装到 IDE

1. `File > Settings > Plugins > ⚙ > Install Plugin from Disk...`
2. 选择构建产物 `.zip` 文件
3. 重启 IDE

### IDE 兼容性

- IntelliJ IDEA 2026.1+（since-build `261`）
- 其他 JetBrains IDE（WebStorm、PhpStorm、PyCharm 等）基于相同平台版本也可使用

## 使用方法

### 状态栏交互

状态栏右侧显示 `行情数据 ↻ ⚙`：

- **点击行情数据区域** — 弹出浮窗，展示所有标的最新行情
- **点击 ↻** — 手动刷新一次
- **点击 ⚙** — 直接打开插件设置页

### 浮窗交互

- 浮窗表格中的名称列为超链接样式（蓝色下划线）
- **点击任意一行** — 在浏览器中打开对应的东方财富详情页

### 设置页

`File > Settings > Tools > Market Watcher`

- **添加标的** — 先在下拉框选择类别（A股/港股/基金场内/基金场外）；A股/港股支持中文/拼音/代码搜索，选择下拉项或回车/点击"添加"；基金类别直接输入 6 位代码即可
- **管理列表** — 删除、上移、下移
- **刷新间隔** — 秒为单位，`0` 或负数表示纯手动刷新
- **导入/导出** — JSON 格式的配置文件

## 技术栈

- Kotlin 2.3 + JVM 21
- IntelliJ Platform Plugin SDK 2026.1
- Gradle 8.12 + intellij-platform Gradle Plugin 2.5.0
- OkHttp 4.12（HTTP 客户端）
- Gson 2.10（JSON 解析）

## 项目结构

```
src/main/kotlin/com/marketwatcher/
├── fetcher/           # 数据抓取与解析
│   ├── FundOffshoreParser.kt # 场外基金本地估值（持仓加权）
│   ├── QuoteParser.kt        # 解析器接口
│   ├── TencentParser.kt      # 腾讯财经（A股/港股/ETF 实时行情兜底源）
│   └── SinaParser.kt         # 新浪财经（A股/港股/ETF 实时行情 + 批量）
├── service/           # 核心业务逻辑
│   ├── AssetCategory.kt      # 资产类别枚举 + WatchItem 数据类
│   ├── FundHoldingCache.kt   # 场外基金持仓/净值抓取与缓存
│   ├── QuoteData.kt          # 行情数据模型
│   ├── QuoteService.kt       # 行情调度服务（定时/手动刷新）
│   ├── SuggestItem.kt        # 搜索建议数据模型
│   └── SymbolSearchService.kt # 东方财富搜索 API 对接
├── settings/          # IDE 设置页
│   ├── MarketWatcherConfigurable.kt  # 设置界面 UI
│   └── MarketWatcherSettings.kt      # 配置持久化
└── ui/                # 用户界面组件
    ├── MarketStatusBarWidget.kt       # 状态栏小组件
    ├── MarketStatusBarWidgetFactory.kt # Widget 工厂
    ├── QuotePopupPanel.kt              # 行情浮窗面板
    └── SymbolSearchField.kt           # 智能搜索输入框
```

## 数据源说明

| 数据源 | 用途 | 接口 |
|--------|------|------|
| 新浪财经 `hq.sinajs.cn` | A 股/港股/ETF 实时行情（含批量，主源） | 实时成交价、涨跌幅 |
| 腾讯财经 `qt.gtimg.cn` | A 股/港股/ETF 实时行情（兜底源） | 主源失败时的降级回退 |
| 东方财富 `FundArchivesDatas(jjcc)` | 场外基金前十大 A 股持仓 + 占净值比 | 持仓加权估算用 |
| 东方财富 `pingzhongdata/{code}.js` | 场外基金昨日单位净值 | 估算基数 |

> **场外基金估算法**：政策调整后天天基金估值接口（fundgz）已停用。改为「前十大 A 股持仓加权」本地估算：
> `估算净值 = 昨净值 × (1 + Σ(持仓占净值比ᵢ × 个股今日涨跌幅ᵢ))`，盘中随持仓股波动。
> 仅覆盖前十大持仓（通常占净值 30%~70%），其余仓位按 0 收益处理，浮窗 tooltip 标注覆盖度与季报日期，**仅供参考，非官方实时净值**。

## License

MIT
