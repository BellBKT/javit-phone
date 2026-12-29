package com.javit.companion.ui.centers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javit.companion.core.market.BkMarketClient
import com.javit.companion.core.market.MarketQuote
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.viewmodel.JavitViewModel
import java.util.Locale

@Composable
internal fun MarketSettingsPage(vm: JavitViewModel) {
    val settings by vm.settings.collectAsState()
    val snap by vm.marketSnapshot.collectAsState()
    val loading by vm.marketLoading.collectAsState()
    val notice by vm.notice.collectAsState()

    var symbolsInput by remember(settings.marketSymbols) { mutableStateOf(settings.marketSymbols) }
    var alertSym by remember { mutableStateOf("GOLD_THB") }
    var alertOp by remember { mutableStateOf("below") }
    var alertTarget by remember { mutableStateOf("") }

    val alerts = remember(settings.marketAlertsJson) {
        BkMarketClient.parseAlertsJson(settings.marketAlertsJson)
    }

    LaunchedEffect(Unit) {
        if (snap.quotes.isEmpty() && settings.marketEnabled) {
            vm.refreshMarketNow()
        }
    }

    // 1. Live Gold Hero Card (Thai Gold Bar 96.5% + XAU/USD + Sparkline)
    BkHudCard(active = settings.marketEnabled, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.ShowChart, contentDescription = null, tint = BkColors.Amber, modifier = Modifier.size(20.dp))
                    Text("ราคาทองคำ & ตลาดสด", color = BkColors.Amber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                OutlinedButton(
                    onClick = { vm.refreshMarketNow() },
                    enabled = !loading,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(if (loading) "กำลังโหลด..." else "รีเฟรชสด", fontSize = 11.sp)
                }
            }

            if (snap.goldThbBaht > 0.0) {
                val up = snap.goldChangePct >= 0.0
                val chgColor = if (up) BkColors.Emerald else BkColors.Crimson
                val goldSpark = snap.quotes.firstOrNull { it.symbol.equals("GC=F", true) }?.sparkline.orEmpty()

                Surface(
                    color = Color(0xFF141106),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BkColors.Amber.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("ทองคำแท่งไทย 96.5% (ประมาณการ/บาท)", fontSize = 10.sp, color = BkColors.TextSecondary)
                                Text(
                                    "฿${String.format(Locale.US, "%,.0f", snap.goldThbBaht)}",
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = BkColors.Amber
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "XAU \$${String.format(Locale.US, "%,.1f", snap.goldUsd)}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = BkColors.TextPrimary
                                )
                                Text(
                                    "${if (up) "+" else ""}${String.format(Locale.US, "%.2f", snap.goldChangePct)}% · \$1=฿${String.format(Locale.US, "%.2f", snap.usdThb)}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = chgColor
                                )
                            }
                        }
                        if (goldSpark.size >= 2) {
                            MarketSparklineCanvas(
                                points = goldSpark,
                                lineColor = chgColor,
                                modifier = Modifier.fillMaxWidth().height(54.dp)
                            )
                        }
                    }
                }
            } else if (snap.error.isNotBlank()) {
                Text(snap.error, fontSize = 11.sp, color = BkColors.Crimson)
            } else {
                Text("กำลังดึงข้อมูลราคาทองคำและหุ้นสด (ฟรี ไม่ใช้ API Key)...", fontSize = 11.sp, color = BkColors.TextSecondary)
            }

            // Watchlist Sparkline Cards
            snap.quotes.filterNot { it.symbol.equals("GC=F", true) }.forEach { q ->
                MarketQuoteRow(q)
            }
        }
    }

    // 2. Watchlist & Refresh Settings (Also synced to 2.8" ES3C28P screen!)
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("เปิดระบบตลาดสด & ส่งกราฟไปบอร์ด 2.8\"", color = BkColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("ดึงราคาทอง/หุ้นอัตโนมัติ และส่งกราฟเข้าจอ ES3C28P ผ่าน Wi-Fi บ้าน", fontSize = 10.sp, color = BkColors.TextSecondary)
                }
                Switch(
                    checked = settings.marketEnabled,
                    onCheckedChange = { on ->
                        vm.updateSettings { it.copy(marketEnabled = on) }
                        if (on) vm.refreshMarketNow()
                    }
                )
            }

            Text("ความถี่อัปเดตอัตโนมัติ:", fontSize = 11.sp, color = BkColors.TextSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1 to "1 นาที", 5 to "5 นาที", 15 to "15 นาที", 30 to "30 นาที").forEach { (min, lbl) ->
                    FilterChip(
                        selected = settings.marketRefreshMin == min,
                        onClick = { vm.updateSettings { it.copy(marketRefreshMin = min) } },
                        label = { Text(lbl, fontSize = 10.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            OutlinedTextField(
                value = symbolsInput,
                onValueChange = { symbolsInput = it },
                label = { Text("รายการหุ้น / คริปโต (คั่นด้วยจุลภาค ,)") },
                placeholder = { Text("GC=F,BTC-USD,NVDA,TSLA,PTT.BK,^SET.BK") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text("แตะเพิ่ม/ลบด่วน:", fontSize = 10.sp, color = BkColors.TextSecondary)
            val quickSyms = listOf("GC=F" to "ทอง", "BTC-USD" to "BTC", "ETH-USD" to "ETH", "NVDA" to "NVDA", "TSLA" to "TSLA", "AAPL" to "AAPL", "PTT.BK" to "PTT", "DELTA.BK" to "DELTA", "^SET.BK" to "SET")
            val curList = remember(symbolsInput) { BkMarketClient.parseSymbols(symbolsInput) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                quickSyms.chunked(3).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowItems.forEach { (sym, lbl) ->
                            val active = curList.any { it.equals(sym, true) }
                            FilterChip(
                                selected = active,
                                onClick = {
                                    val next = curList.toMutableList()
                                    if (active) next.removeAll { it.equals(sym, true) } else next.add(sym)
                                    symbolsInput = next.joinToString(",")
                                },
                                label = { Text(lbl, fontSize = 10.sp, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    vm.updateSettings { it.copy(marketSymbols = symbolsInput.trim()) }
                    vm.refreshMarketNow()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("บันทึกรายการ & ดึงกราฟใหม่ทันที", fontSize = 12.sp)
            }
        }
    }

    // 3. Price Alerts + Satellite Voice Broadcast
    BkHudCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(18.dp))
                Text("แจ้งเตือนราคา (ออกเสียงมือถือ + บอร์ดรอง)", color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("GOLD_THB" to "ทองไทย", "GC=F" to "XAU$", "BTC-USD" to "BTC", "NVDA" to "NVDA").forEach { (sym, lbl) ->
                    FilterChip(
                        selected = alertSym == sym,
                        onClick = { alertSym = sym },
                        label = { Text(lbl, fontSize = 10.sp, maxLines = 1) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = alertOp == "below",
                    onClick = { alertOp = "below" },
                    label = { Text("ลงถึง ≤", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = alertOp == "above",
                    onClick = { alertOp = "above" },
                    label = { Text("ขึ้นถึง ≥", fontSize = 11.sp) }
                )
                OutlinedTextField(
                    value = alertTarget,
                    onValueChange = { alertTarget = it },
                    label = { Text("ราคาเป้าหมาย") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Button(
                onClick = {
                    val v = alertTarget.replace(",", "").toDoubleOrNull()
                    if (v != null && v > 0.0) {
                        vm.addPriceAlert(alertSym, alertOp, v)
                        alertTarget = ""
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.AddAlert, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("เพิ่มแจ้งเตือนราคา", fontSize = 12.sp)
            }

            if (alerts.isEmpty()) {
                Text("ยังไม่มีแจ้งเตือนราคา — ตั้งด้านบน หรือสั่งด้วยเสียงว่า \"เตือนด้วยถ้าทองลงต่ำกว่า 43000\"", fontSize = 11.sp, color = BkColors.TextSecondary)
            } else {
                alerts.forEach { a ->
                    Surface(
                        color = Color(0xFF06162E),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, BkColors.Border, RoundedCornerShape(8.dp))
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${if (a.symbol == "GOLD_THB") "ทองแท่งไทย 96.5%" else a.symbol} ${if (a.operator == "below") "≤" else "≥"} ${String.format(Locale.US, "%,.0f", a.target)}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (a.enabled) BkColors.Amber else BkColors.TextSecondary,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Switch(checked = a.enabled, onCheckedChange = { vm.togglePriceAlert(a.id, it) })
                            IconButton(onClick = { vm.deletePriceAlert(a.id) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "ลบ", tint = BkColors.Crimson, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            if (notice.isNotEmpty()) Text(notice, fontSize = 11.sp, color = BkColors.Emerald)
        }
    }
}

@Composable
private fun MarketQuoteRow(q: MarketQuote) {
    val up = q.changePct >= 0.0
    val col = if (up) BkColors.Emerald else BkColors.Crimson
    Surface(
        color = Color(0xFF06162E),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, BkColors.Border, RoundedCornerShape(10.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(Modifier.width(72.dp)) {
                Text(q.label, color = BkColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                Text(q.symbol, color = BkColors.TextSecondary, fontSize = 9.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
            if (q.sparkline.size >= 2) {
                MarketSparklineCanvas(
                    points = q.sparkline,
                    lineColor = col,
                    modifier = Modifier.weight(1f).height(32.dp)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    BkMarketClient.formatCompactPrice(q.price, q.currency),
                    color = BkColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    "${if (up) "+" else ""}${String.format(Locale.US, "%.2f", q.changePct)}%",
                    color = col,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun MarketSparklineCanvas(
    points: List<Double>,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (points.size < 2) return@Canvas
        val minV = points.minOrNull() ?: return@Canvas
        val maxV = points.maxOrNull() ?: return@Canvas
        val span = (maxV - minV).takeIf { it > 1e-9 } ?: 1.0
        val padY = 4f
        val h = (size.height - padY * 2).coerceAtLeast(1f)
        val stepX = size.width / (points.size - 1).toFloat()

        // Subtle baseline grid
        drawLine(
            color = Color.White.copy(alpha = 0.08f),
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 1f
        )

        val path = Path()
        points.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = ((v - minV) / span).toFloat().coerceIn(0f, 1f)
            val y = padY + h * (1f - norm)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        val lastNorm = ((points.last() - minV) / span).toFloat().coerceIn(0f, 1f)
        drawCircle(
            color = lineColor,
            radius = 4.5f,
            center = Offset(size.width, padY + h * (1f - lastNorm))
        )
    }
}
