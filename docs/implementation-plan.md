# Market Watcher — 实现方案文档：录入即定型 + 场外基金估值

> 状态：**已实施 + 多源抗关闭改造**（2026-07-22 第二轮：场外基金改用新浪 `fu_` 官方当天估值为主源，并以「东财持仓 + 腾讯个股价」本地估算为兜底；股票/场内ETF 以新浪为主、腾讯为兜底。`buildPlugin` 通过）。
> 目标：用户在录入时通过下拉框明确选择资产类别（A股 / 港股 / 美股 / 基金(场内) / 基金(场外)），类别固化进数据结构，彻底消除「裸代码靠前缀猜类型」的歧义；场外基金用「新浪官方当天估值」为主、本地估算兜底，覆盖场外基金。
> 决策：**不做旧数据迁移**（旧自选丢弃，用户重新录入）；`SymbolType` 整体删除；**UI 仅显示当天估值/实时价，不展示净值**（用户需求）；**多源主+兜底**，任一源失效自动降级，不依赖单一接口。

---

## 一、背景

1. **估值接口停用**：东财 `fundgz.1234567.com.cn/js/{code}.js` 已返回 404（政策原因，场外基金不再提供源头估值）。
2. **类型歧义根源**：现有 `settings.symbols` 是 `List<String>` 裸代码，所有路由（A股/港股/美股/基金/场内场外）都靠代码前缀启发式反推，导致：
   - 场内 ETF（如 `510300`）若不加 `sh/sz` 前缀会误入基金估值逻辑；
   - 沪/深判定依赖搜索返回的交易所信息，手输纯代码时易错。
3. **解决思路**：录入时由用户选定类别，类型随数据永久存储，后续路由 / 估值 / 展示全部查表，不再猜。

---

## 二、总体架构变更

### 2.1 数据结构

```kotlin
// 新增枚举（建议放 AssetCategory.kt）
enum class AssetCategory(val displayName: String) {
    A_SHARE("A股"),
    HK_STOCK("港股"),
    US_STOCK("美股"),
    FUND_ONSHORE("基金(场内)"),
    FUND_OFFSHORE("基金(场外)")
}
```

```kotlin
// 新增数据类（建议放 WatchItem.kt）
data class WatchItem(val code: String, val category: AssetCategory)
```

`MarketWatcherSettings.state.symbols` 由 `MutableList<String>` 改为 `MutableList<WatchItem>`。

### 2.2 类别 → 内部代码 + Parser 调度表

| 类别 | 内部代码规范化 | Parser | 数据含义 |
|------|--------------|--------|---------|
| A股 | `600519→sh600519`；`000001→sz000001`（按交易所，见 2.3） | SinaParser | 实时价 |
| 港股 | `00700→hk00700` | SinaParser | 实时价 |
| 美股 | `AAPL→AAPL`（大写，去 `^`） | YahooParser | 实时价 |
| 基金(场内) | `510300→sh510300` | SinaParser | 实时价(ETF) |
| 基金(场外) | `110022→110022`（原样） | **主**：SinaParser(`fu_`) 官方当天估值；**兜**：FundOffshoreParser(东财持仓+腾讯股价) | 当天估值 |

### 2.3 沪/深判定规则（仅 A股 手输纯代码时）

- 搜索选中的：直接用搜索返回的 `mktNum`（1=沪，0=深）；
- 手输纯 6 位：`6`/`9` 开头 → `sh`，`0`/`2`/`3` 开头 → `sz`（覆盖沪深主板/创业板/科创板的 99% 情况）。

### 2.4 场外基金估值数据流（多源主 + 兜底）

```
[110022 场外基金] 每次刷新：
  ├─ 主源：新浪 hq.sinajs.cn/list=fu_110022
  │     └─ 直接返回「当天估值 + 估值涨跌幅」（新浪用全持仓实时算，最准）
  │     → 成功即用 QuoteData(isEstimated=true)，不依赖任何持仓抓取
  └─ 兜底（主源失败才走）：东财持仓 + 腾讯个股价 本地估算
        ├─ 持仓 + 权重：FundArchivesDatas.aspx?type=jjcc（带 Referer）
        │     └─ 解析 unify/r/M.CCCCCC + 占净值比%
        ├─ 昨日净值：pingzhongdata/{code}.js（Data_netWorthTrend 末条）
        └─ 持仓股实时涨跌：腾讯 qt.gtimg.cn 批量（完全不依赖新浪）
              → 估算涨跌幅 = Σ(权重ᵢ/100 × 个股今日涨跌幅ᵢ)
              → 估算净值   = 昨日净值 × (1 + 估算涨跌幅/100)
```

> **多源抗关闭设计（2026-07-22 第二轮）**：新浪 `fu_` 是最准的主源，但用户要求考虑「新浪早晚被政策关闭」。
> 因此股票/场内ETF 以新浪为主、腾讯(`qt.gtimg.cn`)为兜底；场外基金主源为新浪 `fu_`，兜底改为
> 「东财 jjcc 持仓 + 腾讯个股价」本地估算——**兜底链完全不依赖新浪**（持仓来自东财、个股涨跌来自腾讯）。
> 腾讯接口无需 Referer/UA，比新浪更抗反爬，是更稳的兜底源。

> **实测关键结论（2026-07-22）**：东财 `jjcc` 接口**必须以 `fundf10.eastmoney.com` 为 Referer**，否则返回 404；
> `pingzhongdata/{code}.js` 已不含前10持仓权重，权重实际来自 `jjcc`。权重语义实测为「占净值比」，直接加权即可。
> 新浪 `fu_` 格式：`名称,时间,估值,单位净值,累计净值,0,估值涨跌幅,日期,...`，取 估值 为现价、估值涨跌幅 为涨跌幅。

精度说明：
- 主源（新浪官方估值）：全持仓估算，精度最高，等同天天基金估值口径；
- 兜底（本地估算）：仅覆盖前10持仓（占净值 30%~70%），权重为季报日披露有漂移，港股/美股持仓计 0 收益——精度低于主源但保证「有关注数字」；
- **UI 仅显示当天估值 + 涨跌幅，不展示净值/覆盖度**（用户需求）。

### 2.5 算法严谨性（第一性原理推导）

设报告日 R、昨收 Y、盘中 T。持仓 i 今日对基金净值的贡献严格为
`w_iR × rᵢ / (1+f)`（`f`=基金自 R 至今涨跌幅，`rᵢ`=个股今日涨跌幅），
朴素公式 `w_iR × rᵢ` 漏了 `1/(1+f)` 因子——基金上涨越多越**高估**，但量级 <0.3% 净值，v1 可接受。

**三处必须正视的严谨性缺口（已实现处理）：**

- **A（权重语义·已实测确认）**：`FundArchivesDatas(jjcc)` 的权重实测为「占净值比」（110022 茅台 9.77%、美的 9.31%…合计 67.6%，符合前10集中度），**非「占股票市值比」**，故直接加权，无需再乘股票仓位%。编码前已抓真实数据确认。
- **B（最大误差源）覆盖缺口**：前10占净值约 30~70%，其余按 0 收益。UI 如实展示「覆盖度 X%」（如 〔估〕+ tooltip「覆盖度 67.6%（季报 2026-06-30）」）；v2 可用 `Data_assetAllocation` 给其余部分建模。
- **C 非 A股/债券持仓**：债基、QDII、沪港深基金前10含债券或港股/美股，Sina 取不到 → 计 0 收益，估计偏平；取不到的持仓计 0 并在 tooltip 说明。

**裁定**：作为轻量盯盘 widget 的 v1，该「持仓加权法」合理且足够严谨，等同天天基金停服前同源算法的简化版；A 已验证、B/C UI 已明确标注。

---

## 三、文件改动清单

### 新增文件

| 文件 | 内容 |
|------|------|
| `service/AssetCategory.kt` | `enum class AssetCategory`（含 `displayName`、`normalize(raw, mktNum?)`、`toSearchType()`） |
| `service/WatchItem.kt` | `data class WatchItem(code, category)` |
| `fetcher/FundOffshoreParser.kt` | 场外基金【兜底】估值 Parser（东财持仓 + 腾讯股价本地估算） |
| `fetcher/TencentParser.kt` | 腾讯行情兜底 Parser（qt.gtimg.cn，A股/港股/ETF 实时价，无需 Referer） |
| `service/FundHoldingCache.kt` | 持仓抓取 + 磁盘缓存（6h TTL），供场外基金兜底估算 |

### 修改文件

#### 1. `settings/MarketWatcherSettings.kt`
- `symbols: MutableList<String>` → `watchItems: MutableList<WatchItem>`（旧字段删除，不做迁移）。
- 默认自选置空（`State` 初值 `watchItems = mutableListOf()`），用户重新录入；如需示例可给 1~2 条带 `category` 的 `WatchItem`。
- `loadState()` 仅赋值 `_state = state`，无迁移逻辑。

#### 2. `service/SymbolType.kt`
- **整体删除**：无迁移需求，`detect()` 失去用途；`toDisplay`/`fromDisplay` 由 `WatchItem` 的 `category.label` 直接生成，不再需要类型反推。

#### 3. `service/QuoteService.kt`
- 新增 `categoryParser: Map<AssetCategory, QuoteParser>` 注册表，dispatch 改为 `categoryParser[item.category]!!.fetch(item.code)`，**彻底移除 `parsers.firstOrNull { supports() }` 的启发式**。
- `fetchAll()` 遍历 `state.watchItems`，按 `item.category` 取 Parser：
  - `A_SHARE / HK_STOCK / FUND_ONSHORE` → **主** SinaParser，**兜** TencentParser（主失败自动降级）
  - `US_STOCK` → YahooParser
  - `FUND_OFFSHORE` → **主** SinaParser(`fu_`) 当天估值，**兜** FundOffshoreParser（东财持仓+腾讯股价）
- **`quotes` 改为 `AtomicReference<List<QuoteData>>`**，`fetchAll` 末尾一次性 `set(newList)` 原子替换，消除现有 `clear()+addAll()` 的空窗闪烁。UI 读取整份快照。
- `validateSymbol(code, category): ValidationResult`（密封类 `Ok`/`Invalid(reason)`），不再返回 `QuoteData`；按类别做可达性校验（基金校验 6 位纯数字、美股校验字母、A股/港股校验可加前缀）。
- 顺序重建：仍按 `watchItems` 顺序构建 `newList`（上移/下移后状态栏即时更新）。
- `QuoteParser.supports()` 从接口移除（dispatch 不再依赖）；保留 `fetch(code)` 即可。

#### 4. `fetcher/SinaParser.kt`
- 新增 `fetchBatch(codes)` / `parseBatchBody(body)`（A股/港股/ETF 批量解析，腾讯兜底复用同构的 `parseBatchBody`）。
- 新增 `buildOffshoreUrl(code)` + `parseOffshore(symbol, body)`：场外基金 `fu_{code}` 当天估值（字段 `名称,时间,估值,单位净值,累计净值,0,估值涨跌幅,...`，取 估值 为现价、估值涨跌幅 为涨跌幅，`isEstimated=true`）。
- 现有单 `fetch(code)` 逻辑不变；`FUND_ONSHORE` 的 `sh510300` 等同 A股处理。

#### 5. `fetcher/YahooParser.kt`
- 处理 `US_STOCK`，逻辑不变。

#### 6. `fetcher/EastMoneyParser.kt`
- **删除**：`fundgz.1234567.com.cn` 已停用，该类估值逻辑全部废弃；新估值逻辑在 `FundOffshoreParser.kt`（见新增文件表）。

#### 7. `service/FundHoldingCache.kt`（新增）
- `getHoldings(code: String): FundHolding?`：
  - 检查磁盘缓存（`<PathManager.getSystemPath()>/market-watcher/cache/{code}.json`），未过期（6h TTL）直接返回；
  - 否则并发去重后分别拉两个接口并合并：
    - 持仓 + 权重：`https://fundf10.eastmoney.com/FundArchivesDatas.aspx?type=jjcc&code={code}&topline=10`（解析 `<tr>` 中 `unify/r/M.CCCCCC` + `XX.XX%`，仅 A 股 M=1/0 计入）；
    - 昨日净值 + 名称：`https://fund.eastmoney.com/pingzhongdata/{code}.js`（`Data_netWorthTrend` 末条 `y`、`fS_name`）。
  - **并发去重**：内部用 `ConcurrentHashMap<String, Future<FundHolding?>>`，同一基金并发刷新只抓一次（避免启动期 N 倍抓取）。
- `FundHolding` 结构：`fundName, navYest, reportDate, holdings: List<Holding(symbol, name, weightPct)>`，`coverage = Σ weightPct`（供 UI 展示覆盖度）。
- `estimate(holding, priceMap): Pair<estNav, estPct>`：`Σ(weightᵢ/100 × priceMap[symbol].changePct)`，取不到的持仓计 0 收益；`estPct` 即估算涨跌幅，`estNav = navYest × (1 + estPct/100)`。
- **权重语义已实测确认**（见 2.4 备注）：jjcc 权重为「占净值比」，直接加权即可。

#### 8. `service/SymbolSearchService.kt`
- `search(keyword: String, category: AssetCategory): List<SuggestItem>`：按类别传东财 `type`（A股=11，港股=12，美股=13；基金(场外)按决策**仅代码输入，不走搜索**）。
- `toPrefixedCode()` 简化：因类别已知，规范化直接调用 `AssetCategory.normalize()`，去掉原 `UniversalIndex` 等分支。
- `SuggestItem` 增加 `category` 字段（或添加时直接用当前下拉类别）。

#### 9. `ui/SymbolSearchField.kt`
- 前置一个类别 `JComboBox<AssetCategory>`。
- 类别切换时：联动搜索 `type`；若选「基金(场外)」则隐藏搜索框、改为纯代码输入框（按决策仅代码）。
- `onAdd` 回调签名改为 `onAdd(rawCode: String, category: AssetCategory)`。

#### 10. `settings/MarketWatcherConfigurable.kt`
- 自选表增加「类别」列（`AssetCategory.displayName`），单元格用下拉编辑。
- 录入区改为 `[类别▼] [SymbolSearchField] [添加]`；`doAdd(rawCode, category)`：规范化 → `validateSymbol` → 写入 `watchItems`。
- `apply()` 序列化 `watchItems`（移除旧 `symbols` 相关）。

#### 11. `ui/QuotePopupPanel.kt`
- 场外基金行显示「〔估〕」标识 + 当天估值；Tooltip 仅提示「盘中估值（非官方实时净值）」，**不展示净值/覆盖度**（用户需求）。
- `buildDetailUrl()` 对 6 位场外基金 → `fund.eastmoney.com/{code}.html`，场内 `sh510300` → `quote.eastmoney.com/sh510300.html`。

#### 12. `service/QuoteData.kt`
- 仅保留 `isEstimated: Boolean`（标记当天估值为估算值）；**已移除 `navYest`/`reportDate`/`estimateCoverage`**（UI 不展示净值）。`estimateTooltip()` 返回通用提示。

#### 13. `README.md`
- 更新录入流程（先选类别）、场外基金估值原理与精度说明、数据源清单。

---

## 五、风险与待确认

1. **jjcc 接口结构**：前10持仓 + 占净值比来自 `FundArchivesDatas.aspx?type=jjcc`（非 `pingzhongdata`，后者已不含持仓权重）；每行 `unify/r/M.CCCCCC` + `XX.XX%`，已实测确认。
2. **Sina 批量请求长度**：持仓股汇总后单次 URL 可能较长（数十只），实测未超限；若超限则分批。
3. **缓存目录**：使用 `com.intellij.openapi.application.PathManager.getSystemPath()` 下建 `market-watcher/cache/`，避免污染用户项目。
4. **估值失败兜底**：持仓抓取失败时该场外基金行显示「估值不可用」，不崩溃、不影响其他标的。

---

## 六、验证步骤

1. 编译：IDEA `Build > Build Project`（或本地 Gradle，需联网拉 wrapper）。
2. 录入各类型：A股/港股/美股/基金(场内)/基金(场外) 各加 1 只，确认状态栏与浮窗显示正确。
3. 场外基金：确认显示估算净值 + 昨净值 + 精度提示；盘中随持仓股波动。
4. 排序：设置里上移某标的 → Apply → 状态栏置顶项即时更新。
5. 空自选启动正常；录入各类别后 Apply 并重启 IDE → 确认 `watchItems` 持久化、类别不丢失。
6. 跳转：浮窗点击场外/场内基金 → 正确打开东财页面。
7. 打包：`./gradlew buildPlugin` → `build/distributions/*.zip` 安装验证。
