package com.javit.companion.ui.centers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.viewmodel.JavitViewModel

@Composable
fun MemoryCenter(vm: JavitViewModel, initialQuery: String?) {
    val consolidate by vm.consolidateMemory.collectAsState()
    CenterShell(
        vm = vm,
        icon = Icons.Default.Memory,
        title = "ศูนย์ความจำระยะยาว (Memory Center)",
        subtitle = buildString {
            append("รองรับรูปแบบไฟล์ ltm.jsonl + Atomic .tmp/.bak และเตรียมพอร์ต BM25 ภาษาไทย + Knowledge Graph (R4)")
            if (!initialQuery.isNullOrBlank()) append("\nคำค้นที่สั่งมา: \"$initialQuery\"")
        },
        extraContent = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("สรุปความจำอัตโนมัติ (Consolidate)", color = Color.White, fontSize = 14.sp)
                    Text(
                        if (consolidate) "เปิดอยู่" else "ปิดอยู่ (ค่าเริ่มต้นแบบ ESP32-S31: จำเฉพาะตอนสั่งตรง ๆ)",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
                Switch(checked = consolidate, onCheckedChange = { vm.setConsolidateMemory(it) })
            }
        }
    )
}

@Composable
fun TasksCenter(vm: JavitViewModel) {
    CenterShell(
        vm = vm,
        icon = Icons.Default.Checklist,
        title = "งานและการแจ้งเตือน (Tasks & Reminders)",
        subtitle = "โครงสร้างหน้าจอพร้อมรับ Tasks, Countdown Timer และ AlarmManager Reminders (แจ้งเตือนตอนจอดับและหลังรีบูต) ในรอบ R4"
    )
}

@Composable
private fun CenterShell(
    vm: JavitViewModel,
    icon: ImageVector,
    title: String,
    subtitle: String,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    val listening by vm.audio.listening.collectAsState()
    val speaking by vm.audio.speaking.collectAsState()
    val busy by vm.busy.collectAsState()
    val notice by vm.notice.collectAsState()
    val hasKey by vm.hasApiKey.collectAsState()

    BkCyberBackground {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                BkHudCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(icon, contentDescription = null, tint = BkColors.Cyan, modifier = Modifier.size(44.dp))
                        Text(title, color = BkColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(subtitle, color = BkColors.TextSecondary, fontSize = 13.sp)
                        if (extraContent != null) {
                            HorizontalDivider(color = BkColors.Border)
                            extraContent()
                        }
                    }
                }
            }

            CenterVoiceBar(
                hasKey = hasKey,
                busy = busy,
                listening = listening,
                speaking = speaking,
                statusText = when {
                    listening -> "กำลังฟัง..."
                    busy -> "กำลังคิด..."
                    notice.isNotEmpty() -> notice
                    else -> "พูดสั่งเปิดหน้าอื่น เช่น 'เปิดหน้าสวิตช์ไฟ Tuya' หรือ 'กลับหน้าแรก'"
                },
                onMic = { vm.talk() }
            )
        }
    }
}
