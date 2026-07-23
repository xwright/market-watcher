package com.marketwatcher.fetcher

import com.marketwatcher.service.FundHoldingCache
import com.marketwatcher.service.QuoteData

/**
 * 场外基金估值 Parser（替代已停用的东财 fundgz 估值接口）。
 *
 * 算法：前十大 A 股持仓加权法
 *   估算涨跌幅 ≈ Σ ( 持仓占净值比ᵢ / 100 × 个股今日涨跌幅ᵢ )
 *   估算净值   = 昨净值 × (1 + 估算涨跌幅 / 100)
 *
 * 数据来源：
 *   - 前十大持仓 + 占净值比：东方财富 FundArchivesDatas(jjcc)
 *   - 昨净值：东方财富 pingzhongdata（Data_netWorthTrend 末条）
 *   - 个股实时涨跌：腾讯批量接口（由 QuoteService 注入 fetchStocks，完全不依赖新浪）
 *
 * 注意：本 Parser 是场外基金的【兜底】路径（新浪 fu_ 主源失效时启用），
 * 仅覆盖前十大 A 股持仓（约 30~70%），精度低于新浪官方估值。
 */
class FundOffshoreParser {

    companion object {
        val instance: FundOffshoreParser = FundOffshoreParser()
    }

    fun estimate(
        symbol: String,
        fetchStocks: (List<String>) -> Map<String, QuoteData>
    ): QuoteData {
        val holding = FundHoldingCache.instance.getHoldings(symbol)
        if (holding == null) {
            return QuoteData(symbol, symbol, 0.0, 0.0, 0.0,
                failed = true, failReason = "无法获取持仓/净值，请确认代码")
        }

        val codes = holding.holdings.map { it.symbol }
        val priceMap = fetchStocks(codes)

        // 仅 A 股持仓参与；取不到实时价的按 0 收益处理
        var weightedPct = 0.0
        for (h in holding.holdings) {
            val r = priceMap[h.symbol]?.changePct ?: 0.0
            weightedPct += (h.weightPct / 100.0) * r
        }

        val estNav = holding.navYest * (1 + weightedPct / 100.0)
        return QuoteData(
            symbol = symbol,
            name = holding.fundName,
            price = estNav,
            change = estNav - holding.navYest,
            changePct = weightedPct,
            isEstimated = true
        )
    }
}
