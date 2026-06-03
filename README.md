# Market Watcher

一款 JetBrains IDE 插件，在状态栏实时盯盘，支持 A 股、港股、美股、基金。

## 功能特性

- **状态栏实时行情** — 置顶标的涨跌幅常驻 IDE 右下角状态栏
- **智能搜索添加** — 支持中文、拼音、代码搜索，带下拉联想（数据来源：东方财富）
- **点击查看详情** — 弹出浮窗展示所有标的价格/涨跌幅，点击名称跳转东方财富详情页
- **手动/自动刷新** — 可配置自动刷新间隔，也可设为纯手动模式（`0` 或负数）节省性能
- **排序管理** — 支持上移/下移调整顺序，第一行即为状态栏置顶显示
- **导入/导出** — 配置支持 JSON 格式导出与导入

## 支持的标的类型

| 类型 | 代码格式 | 数据源 | 示例 |
|------|----------|--------|------|
| A 股 | `sh600519` / `sz000001` | 新浪财经 | 贵州茅台、平安银行 |
| 港股 | `hk00700` | 新浪财经 | 腾讯控股 |
| 美股 | `AAPL` / `MSFT` | Yahoo Finance | 苹果、微软 |
| 基金 | `110022` / `005827` | 东方财富（天天基金估算净值） | 易方达消费、广发医疗 |

## 安装

### 从源码构建

```bash
# 环境要求：JDK 21 + Gradle 8.12+
./gradlew buildPlugin
```

构建产物：`build/distributions/MarketWatcher-1.0.0.zip`

### 安装到 IDE

1. `File > Settings > Plugins > ⚙ > Install Plugin from Disk...`
2. 选择构建产物 `.zip` 文件
3. 重启 IDE

### IDE 兼容性

- IntelliJ IDEA 2025.1+（since-build `261`）
- 其他 JetBrains IDE（WebStorm、PyCharm 等）基于相同平台版本也可使用

## 使用方法

### 状态栏交互

状态栏右侧显示 `行情数据   ↻   ⚙`：

- **点击行情数据区域** — 弹出浮窗，展示所有标的最新行情
- **点击 ↻** — 手动刷新一次
- **点击 ⚙** — 直接打开插件设置页

### 浮窗交互

- 浮窗表格中的名称列为超链接样式（蓝色下划线）
- **点击任意一行** — 在浏览器中打开对应的东方财富详情页

### 设置页

`File > Settings > Tools > Market Watcher`

- **添加标的** — 搜索框支持中文/拼音/代码搜索，选择下拉项或点击"添加"按钮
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
│   ├── EastMoneyParser.kt    # 天天基金（基金估算净值）
│   ├── QuoteParser.kt        # 解析器接口
│   ├── SinaParser.kt         # 新浪财经（A股/港股实时行情）
│   └── YahooParser.kt        # Yahoo Finance（美股实时行情）
├── service/           # 核心业务逻辑
│   ├── QuoteData.kt          # 行情数据模型
│   ├── QuoteService.kt       # 行情调度服务（定时/手动刷新）
│   ├── SuggestItem.kt        # 搜索建议数据模型
│   ├── SymbolSearchService.kt # 东方财富搜索 API 对接
│   └── SymbolType.kt         # 标的类型识别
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
| 新浪财经 `hq.sinajs.cn` | A 股/港股实时行情 | 实时成交价、涨跌幅 |
| 天天基金 `fundgz.1234567.com.cn` | 基金盘中估算净值 | 估算净值 gsz、估算涨跌幅 gszzl |
| Yahoo Finance `query1.finance.yahoo.com` | 美股实时行情 | regularMarketPrice |

> 注意：基金在盘中显示的是**估算净值**，非真实成交价。收盘后显示昨日净值。

## License

MIT
