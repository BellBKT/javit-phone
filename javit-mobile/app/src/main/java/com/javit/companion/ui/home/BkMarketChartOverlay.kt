package com.javit.companion.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javit.companion.core.market.BkMarketClient
import com.javit.companion.core.market.MarketCandle
import com.javit.companion.core.market.MarketSnapshot
import com.javit.companion.ui.centers.RealCandlestickChart
import com.javit.companion.ui.theme.BkColors
import java.util.Locale

/**
 * Floating semi-transparent Live Candlestick Chart Overlay for the Home Robot Screen.
 * Supports International Gold (XAU/USD default with 1-tap Thai Gold 96.5% toggle) plus BTC/Stocks.
 */
@Composable
fun BkMarketChartOverlay(
    selectedSymbol: String,
    snapshot: MarketSnapshot,
    loading: Boolean,
    onSelectSymbol: (String) -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var goldInUsd by remember { mutableStateOf(true) }

    val quotes = snapshot.quotes
    val activeQuote = remember(selectedSymbol, quotes) {
        quotes.firstOrNull { it.symbol.equals(selectedSymbol, ignoreCase = true) }
            ?: quotes.firstOrNull { it.symbol.equals("GC=F", ignoreCase = true) }
            ?: quotes.firstOrNull()
    }
    val isGold = activeQuote == null ||
        activeQuote.symbol.equals("GC=F", ignoreCase = true) ||
        activeQuote.symbol.equals("XAUUSD=X", ignoreCase = true)

    Surface(
        color = Color(0xEC050D1E),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.5.dp, BkColors.Amber.copy(alpha = 0.8f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top bar: Title + Refresh + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ShowChart, contentDescription = null, tint = BkColors.Amber, modifier = Modifier.size(18.dp))
                    Text(
                        if (isGold) {
                            if (goldInUsd) "กราฟทองคำโลก (XAU/USD)" else "กราฟทองคำแท่งไทย 96.5%"
                        } else {
                            "กราฟสด ${activeQuote?.label ?: selectedSymbol}"
                        },
                        color = BkColors.Amber,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onRefresh, enabled = !loading, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "รีเฟรช",
                            tint = if (loading) BkColors.TextSecondary else BkColors.Cyan,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Surface(
                        color = Color(0xCCDC2626),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { onClose() }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "ปิดกราฟ", tint = Color.White, modifier = Modifier.size(13.dp))
                            Text("ปิด", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Quick Watchlist symbol chips + Gold USD/THB toggle
            if (quotes.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    quotes.forEach { q ->
                        val isCur = activeQuote?.symbol.equals(q.symbol, ignoreCase = true)
                        val chipLabel = if (q.symbol.equals("GC=F", true)) "XAU/USD" else q.label
                        FilterChip(
                            selected = isCur,
                            onClick = { onSelectSymbol(q.symbol) },
                            label = { Text(chipLabel, fontSize = 10.sp, maxLines = 1) }
                        )
                    }
                    if (isGold) {
                        FilterChip(
                            selected = !goldInUsd,
                            onClick = { goldInUsd = !goldInUsd },
                            label = { Text(if (goldInUsd) "สลับ ฿ ไทย" else "สลับ \$ โลก", fontSize = 10.sp, maxLines = 1) }
                        )
                    }
                }
            }

            // Price Header + Real OHLC Candlestick Chart
            if (activeQuote == null) {
                Box(
                    Modifier.fillMaxWidth().height(120.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (loading) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CircularProgressIndicator(color = BkColors.Amber, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Text("กำลังดึงกราฟราคาสด...", color = BkColors.TextSecondary, fontSize = 11.sp)
                        }
                    } else {
                        Text(
                            snapshot.error.ifBlank { "ยังไม่มีข้อมูลกราฟ กดปุ่มรีเฟรชด้านบนครับ" },
                            color = BkColors.Amber,
                            fontSize = 11.sp
                        )
                    }
                }
            } else {
                val up = if (isGold) snapshot.goldChangePct >= 0.0 else activeQuote.changePct >= 0.0
                val chgPct = if (isGold) snapshot.goldChangePct else activeQuote.changePct
                val chgColor = if (up) BkColors.Emerald else BkColors.Crimson

                val displayPrice = when {
                    isGold && goldInUsd -> "\$${String.format(Locale.US, "%,.2f", if (snapshot.goldUsd > 0.0) snapshot.goldUsd else activeQuote.price)}"
                    isGold && !goldInUsd -> "฿${String.format(Locale.US, "%,.0f", snapshot.goldThbBaht)}"
                    else -> BkMarketClient.formatCompactPrice(activeQuote.price, activeQuote.currency)
                }
                val subPrice = when {
                    isGold && goldInUsd && snapshot.goldThbBaht > 0.0 -> "ทองไทย ฿${String.format(Locale.US, "%,.0f", snapshot.goldThbBaht)} · \$1=฿${String.format(Locale.US, "%.2f", snapshot.usdThb)}"
                    isGold && !goldInUsd && snapshot.goldUsd > 0.0 -> "XAU \$${String.format(Locale.US, "%,.2f", snapshot.goldUsd)} / oz"
                    else -> "${activeQuote.symbol} · ${activeQuote.rangeLabel}"
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            displayPrice,
                            color = if (isGold) BkColors.Amber else Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(subPrice, color = BkColors.TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    }
                    Surface(
                        color = chgColor.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "${if (up) "▲ +" else "▼ "}${String.format(Locale.US, "%.2f", chgPct)}%",
                            color = chgColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                val scale = if (isGold && !goldInUsd && snapshot.goldUsd > 0.0) {
                    snapshot.goldThbBaht / snapshot.goldUsd
                } else 1.0
                val candles = remember(activeQuote.candles, scale) {
                    if (scale == 1.0) activeQuote.candles
                    else activeQuote.candles.map {
                        MarketCandle(it.ts, it.open * scale, it.high * scale, it.low * scale, it.close * scale)
                    }
                }
                val prevClose = activeQuote.prevClose * scale
                val chartCur = if (isGold) {
                    if (goldInUsd) "USD" else "THB"
                } else activeQuote.currency

                if (candles.size >= 2) {
                    RealCandlestickChart(
                        candles = candles,
                        prevClose = prevClose,
                        currency = chartCur,
                        rangeLabel = activeQuote.rangeLabel,
                        chartHeight = 132.dp
                    )
                } else {
                    Text(
                        "กำลังโหลดแท่งเทียนราคาตลาด — กดปุ่มรีเฟรชด้านบนเพื่ออัปเดต",
                        color = BkColors.TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}
