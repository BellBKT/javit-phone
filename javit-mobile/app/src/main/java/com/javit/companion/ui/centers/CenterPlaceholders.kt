package com.javit.companion.ui.centers

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.viewmodel.JavitViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Real interactive Long-Term Memory Center powered by BM25 Thai+EN retrieval (`ltm.jsonl`). */
@Composable
fun MemoryCenter(vm: JavitViewModel, initialQuery: String?) {
    val allItems by vm.memoryStore.items.collectAsState()
    var query by remember(initialQuery) { mutableStateOf(initialQuery.orEmpty()) }
    var newText by remember { mutableStateOf("") }
    val visible = remember(allItems, query) {
        if (query.isBlank()) allItems.reversed() else vm.memoryStore.search(query, limit = 30)
    }

    BkCyberBackground {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Memory, contentDescription = null, tint = BkColors.Cyan)
                        Text("ศูนย์ความจำระยะยาว BM25 (${allItems.size} รายการ)", color = BkColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        placeholder = { Text("ค้นหาความจำภาษาไทย/อังกฤษ...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newText,
                            onValueChange = { newText = it },
                            placeholder = { Text("เพิ่มความจำใหม่ เช่น ชอบแอร์ 24 องศา") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledIconButton(
                            onClick = {
                                if (newText.isNotBlank()) {
                                    vm.addMemory(newText)
                                    newText = ""
                                }
                            },
                            enabled = newText.isNotBlank()
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "เพิ่มความจำ")
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        if (query.isBlank()) "ยังไม่มีความจำที่บันทึกไว้ — สั่ง BK \"จำไว้ว่า...\" หรือพิมพ์เพิ่มด้านบน"
                        else "ไม่พบความจำที่ตรงกับ \"$query\"",
                        color = BkColors.TextSecondary,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visible, key = { it.id }) { item ->
                        BkHudCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.category.uppercase(), color = BkColors.Cyan, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                    Text(item.text, color = BkColors.TextPrimary, fontSize = 13.sp)
                                }
                                IconButton(onClick = { vm.deleteMemory(item.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "ลบ", tint = BkColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Real interactive Tasks & AlarmManager Reminders Center (`tasks.json`). */
@Composable
fun TasksCenter(vm: JavitViewModel) {
    val tasks by vm.tasksStore.tasks.collectAsState()
    var title by remember { mutableStateOf("") }
    var reminderMins by remember { mutableStateOf("") }

    BkCyberBackground {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BkHudCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Alarm, contentDescription = null, tint = BkColors.Amber)
                        Text("งานและการแจ้งเตือน AlarmManager (${tasks.count { !it.done }} ค้างอยู่)", color = BkColors.Amber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        placeholder = { Text("เพิ่มงานหรือการเตือน เช่น ปิดไฟหน้าบ้าน") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = reminderMins,
                            onValueChange = { reminderMins = it.filter { c -> c.isDigit() } },
                            placeholder = { Text("เตือนในอีกกี่นาที (เว้นว่าง=งานทั่วไป)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (title.isNotBlank()) {
                                    vm.addTask(title, reminderMins.toIntOrNull() ?: 0)
                                    title = ""
                                    reminderMins = ""
                                }
                            },
                            enabled = title.isNotBlank()
                        ) { Text("เพิ่ม") }
                    }
                }
            }

            if (tasks.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "ยังไม่มีงานหรือการเตือน — พูดสั่ง BK \"เตือนฉันอีก 15 นาที...\" ได้เลย",
                        color = BkColors.TextSecondary,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(tasks.reversed(), key = { it.id }) { t ->
                        BkHudCard(active = !t.done && t.dueAtMs > 0L, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { vm.toggleTaskDone(t.id) }) {
                                    Icon(
                                        if (t.done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = "เสร็จแล้ว",
                                        tint = if (t.done) BkColors.Emerald else BkColors.Cyan
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        t.title,
                                        color = if (t.done) BkColors.TextSecondary else BkColors.TextPrimary,
                                        textDecoration = if (t.done) TextDecoration.LineThrough else TextDecoration.None,
                                        fontSize = 14.sp
                                    )
                                    if (t.dueAtMs > 0L) {
                                        val time = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(t.dueAtMs))
                                        Text("⏰ เตือนเวลา $time", color = BkColors.Amber, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                    }
                                }
                                IconButton(onClick = { vm.deleteTask(t.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "ลบ", tint = BkColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
