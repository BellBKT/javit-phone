package com.javit.companion.ui.centers

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.javit.companion.core.ai.LiveConnectionState
import com.javit.companion.core.hardware.BkIrBlaster
import com.javit.companion.smarthome.SmartDevice
import com.javit.companion.smarthome.TuyaSign
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import com.javit.companion.ui.theme.BkHudCard
import com.javit.companion.viewmodel.JavitViewModel

@Composable
fun SmartHomeCenter(
    vm: JavitViewModel,
    initialRoomFilter: String?,
    onOpenSystem: () -> Unit
) {
    val state by vm.smartHome.state.collectAsState()
    val routines by vm.routineStore.routines.collectAsState()
    val liveState by vm.liveState.collectAsState()
    val speaking by vm.liveSpeaking.collectAsState()
    val partialText by vm.liveTranscriptIn.collectAsState()
    val listening = liveState == LiveConnectionState.READY
    val busy by vm.busy.collectAsState()
    val notice by vm.notice.collectAsState()
    val hasKey by vm.hasApiKey.collectAsState()

    var selectedRoom by remember {
        mutableStateOf(initialRoomFilter?.trim()?.ifEmpty { null })
    }
    LaunchedEffect(initialRoomFilter) {
        selectedRoom = initialRoomFilter?.trim()?.ifEmpty { null }
    }

    LaunchedEffect(state.configured, state.lastUpdatedMs) {
        if (state.configured && state.lastUpdatedMs == 0L && !state.loading) {
            vm.refreshSmartHome()
        }
    }

    val rooms = remember(state.devices) {
        state.devices.map { it.room }.distinct().sorted()
    }

    val visibleDevices = remember(state.devices, selectedRoom) {
        val filter = selectedRoom
        if (filter == null) state.devices
        else state.devices.filter {
            it.room.contains(filter, ignoreCase = true) || it.name.contains(filter, ignoreCase = true)
        }
    }

    BkCyberBackground {
        Column(modifier = Modifier.fillMaxSize()) {
        // D3 Routines + C2 Built-in IR Blaster quick tactical strip
        if (routines.isNotEmpty() || vm.irBlaster.hasIrEmitter()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(routines, key = { it.id }) { rt ->
                    AssistChip(
                        onClick = { vm.runRoutine(rt.id) },
                        label = { Text("⚡ ${rt.name}", fontSize = 11.sp) }
                    )
                }
                if (vm.irBlaster.hasIrEmitter()) {
                    items(
                        listOf("tv_samsung_power", "tv_lg_power", "tv_sony_power", "fan_hatari_power"),
                        key = { it }
                    ) { pid ->
                        val p = BkIrBlaster.PRESETS.firstOrNull { it.id == pid }
                        if (p != null) {
                            AssistChip(
                                onClick = { vm.sendIrPreset(p.id) },
                                label = { Text("📡 ${p.labelTh}", fontSize = 11.sp) }
                            )
                        }
                    }
                }
            }
        }
        if (!state.configured) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF132238)),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Lightbulb,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            "ยังไม่ได้เชื่อมต่อ Tuya Cloud",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            "ใส่ Access ID / Access Secret หรือนำเข้าไฟล์ tuya.json จากบอร์ดเดิมในหน้าตั้งค่าระบบ (เก็บเข้ารหัสด้วย Android Keystore)",
                            fontSize = 13.sp,
                            color = Color(0xFF94A3B8)
                        )
                        Button(onClick = onOpenSystem) {
                            Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("ไปตั้งค่า Tuya")
                        }
                    }
                }
            }
        } else {
            // Room filter chips + refresh button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedRoom == null,
                            onClick = { selectedRoom = null },
                            label = { Text("ทั้งหมด (${state.devices.size})") }
                        )
                    }
                    items(rooms) { room ->
                        val isSelected = selectedRoom != null && room.contains(selectedRoom!!, ignoreCase = true)
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedRoom = if (isSelected) null else room },
                            label = { Text(room) }
                        )
                    }
                }
                IconButton(onClick = { vm.refreshSmartHome() }, enabled = !state.loading) {
                    Icon(Icons.Default.Refresh, contentDescription = "รีเฟรชอุปกรณ์", tint = Color(0xFF38BDF8))
                }
            }

            if (state.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (state.notice.isNotEmpty()) {
                Text(
                    state.notice,
                    color = Color(0xFFF59E0B),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (visibleDevices.isEmpty() && !state.loading) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (selectedRoom != null) "ไม่พบอุปกรณ์ใน '$selectedRoom'" else "แตะปุ่มรีเฟรชเพื่อโหลดอุปกรณ์ Tuya",
                        color = Color(0xFF94A3B8)
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = visibleDevices,
                        key = { it.id },
                        span = { dev ->
                            if (dev.isAc() || dev.channels > 1 || dev.brightnessPct() != null) GridItemSpan(2)
                            else GridItemSpan(1)
                        }
                    ) { device ->
                        when {
                            device.isAc() -> AcDeviceCard(device, vm)
                            device.channels > 1 -> MultiChannelSwitchCard(device, vm)
                            else -> SingleDeviceCard(device, vm)
                        }
                    }
                }
            }
        }

        // Persistent Voice Command Bar so user can speak right on the Tuya screen
        CenterVoiceBar(
            hasKey = hasKey,
            busy = busy,
            listening = listening,
            speaking = speaking,
            statusText = when {
                speaking -> "BK กำลังตอบเสียงสด..."
                listening && partialText.isNotEmpty() -> "Gemini Live: $partialText"
                listening -> "Gemini 4 Live พร้อมฟัง (สั่งเปิด/ปิดไฟตามชื่อได้เลย)"
                liveState == LiveConnectionState.CONNECTING -> "กำลังเชื่อมต่อ Gemini 4 Live..."
                busy -> "กำลังดำเนินการ..."
                notice.isNotEmpty() -> notice
                else -> "แตะไมค์คุยสด Gemini 4 Live สั่งเปิด/ปิดไฟ หรือกลับหน้าแรก"
            },
            onMic = { vm.talk() }
        )
        }
    }
}

@Composable
private fun SingleDeviceCard(device: SmartDevice, vm: JavitViewModel) {
    val isOn = device.isOn(1)
    val bright = device.brightnessPct()
    var sliderVal by remember(device.id, bright) { mutableFloatStateOf((bright ?: 100).toFloat()) }
    BkHudCard(
        active = isOn,
        onClick = if (device.isSwitchable()) ({ vm.toggleSmartDevice(device.id, 1) }) else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Lightbulb,
                    contentDescription = null,
                    tint = if (isOn) Color(0xFF38BDF8) else Color(0xFF64748B),
                    modifier = Modifier.size(26.dp)
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (device.online) Color(0xFF22C55E) else Color(0xFF64748B))
                )
            }
            Text(
                device.name,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${device.typeLabelTh} · ${device.room}",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (device.isSwitchable()) {
                Text(
                    if (isOn) "เปิดอยู่" else "ปิดอยู่",
                    color = if (isOn) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
            if (bright != null) {
                Text("ความสว่าง ${sliderVal.toInt()}%", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                Slider(
                    value = sliderVal,
                    onValueChange = { sliderVal = it },
                    onValueChangeFinished = { vm.setSmartBrightness(device.id, sliderVal.toInt()) },
                    valueRange = 1f..100f
                )
            }
        }
    }
}

@Composable
private fun MultiChannelSwitchCard(device: SmartDevice, vm: JavitViewModel) {
    val chCount = device.channels.coerceAtMost(8)
    val anyOn = (1..chCount).any { device.isOn(it) }
    var editingNames by remember(device.id) { mutableStateOf(false) }

    if (editingNames) {
        ChannelNamesDialog(
            device = device,
            channelCount = chCount,
            onDismiss = { editingNames = false },
            onSave = { updated ->
                vm.setSmartChannelNames(device.id, updated)
                editingNames = false
            }
        )
    }

    BkHudCard(
        active = anyOn,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(device.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("${device.typeLabelTh} · ${device.room}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { editingNames = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "ตั้งชื่อช่องสวิตช์",
                            tint = BkColors.Cyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (device.online) Color(0xFF22C55E) else Color(0xFF64748B))
                    )
                }
            }
            val allChannels = (1..chCount).toList()
            val perRow = if (device.channelNames.isNotEmpty() || chCount <= 4) 2 else 3
            allChannels.chunked(perRow).forEach { rowChannels ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowChannels.forEach { ch ->
                        val on = device.isOn(ch)
                        val label = device.channelLabel(ch)
                        FilterChip(
                            selected = on,
                            onClick = { vm.toggleSmartDevice(device.id, ch) },
                            label = {
                                Text(
                                    if (on) "$label • เปิด" else label,
                                    fontSize = 12.sp,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF084B6E),
                                selectedLabelColor = BkColors.Cyan
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (rowChannels.size < perRow) {
                        repeat(perRow - rowChannels.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (device.channelNames.isEmpty()) {
                Text(
                    "แตะไอคอนดินสอ (✎) มุมขวาบนเพื่อตั้งชื่อแต่ละช่อง และสั่งเปิด/ปิดด้วยเสียงตามชื่อได้เลย",
                    color = Color(0xFF64748B),
                    fontSize = 10.sp
                )
            }
        }
    }
}

@Composable
private fun ChannelNamesDialog(
    device: SmartDevice,
    channelCount: Int,
    onDismiss: () -> Unit,
    onSave: (Map<Int, String>) -> Unit
) {
    val draft = remember(device.id, device.channelNames) {
        mutableStateMapOf<Int, String>().apply {
            for (ch in 1..channelCount) {
                put(ch, device.channelNames[ch].orEmpty())
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF07162E),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFCBD5E1),
        title = {
            Column {
                Text("ตั้งชื่อช่องสวิตช์", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(device.name, color = BkColors.Cyan, fontSize = 12.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "ตั้งชื่อที่จำง่าย เช่น \"ไฟหน้าบ้าน\" \"ไฟห้องนั่งเล่น\" แล้วพูดสั่ง \"เปิดไฟหน้าบ้าน\" ได้ทันที",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8)
                )
                for (ch in 1..channelCount) {
                    OutlinedTextField(
                        value = draft[ch].orEmpty(),
                        onValueChange = { draft[ch] = it },
                        label = { Text("ช่อง $ch") },
                        placeholder = { Text("เว้นว่างเพื่อใช้ชื่อ ช่อง $ch") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(draft.toMap()) }) {
                Text("บันทึก")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("ยกเลิก")
            }
        }
    )
}

@Composable
private fun AcDeviceCard(device: SmartDevice, vm: JavitViewModel) {
    val isOn = device.isOn(1)
    val remoteTemp = device.effectiveAcTemp()
    var targetTemp by remember(device.id, remoteTemp) { mutableIntStateOf(remoteTemp) }
    val mode = device.effectiveAcMode()
    BkHudCard(
        active = isOn,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.AcUnit, contentDescription = null, tint = Color(0xFF38BDF8))
                    Column {
                        Text(device.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("${device.typeLabelTh} · ${device.room}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    }
                }
                FilledTonalIconButton(onClick = { vm.setSmartAc(device.id, power = !isOn) }) {
                    Icon(
                        Icons.Default.PowerSettingsNew,
                        contentDescription = if (isOn) "ปิดแอร์" else "เปิดแอร์",
                        tint = if (isOn) Color(0xFF22C55E) else Color(0xFF94A3B8)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedIconButton(onClick = {
                    val next = (targetTemp - 1).coerceAtLeast(16)
                    targetTemp = next
                    vm.setSmartAc(device.id, temp = next)
                }) {
                    Icon(Icons.Default.Remove, contentDescription = "ลดอุณหภูมิ")
                }
                Text(
                    "${targetTemp}°C · ${TuyaSign.acModeName(mode).ifEmpty { "cool" }}",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                OutlinedIconButton(onClick = {
                    val next = (targetTemp + 1).coerceAtMost(30)
                    targetTemp = next
                    vm.setSmartAc(device.id, temp = next)
                }) {
                    Icon(Icons.Default.Add, contentDescription = "เพิ่มอุณหภูมิ")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("cool" to "เย็น", "auto" to "ออโต้", "fan" to "พัดลม", "dry" to "แห้ง").forEach { (mKey, label) ->
                    FilterChip(
                        selected = TuyaSign.acModeName(mode) == mKey,
                        onClick = { vm.setSmartAc(device.id, mode = mKey) },
                        label = { Text(label, fontSize = 12.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun CenterVoiceBar(
    hasKey: Boolean,
    busy: Boolean,
    listening: Boolean,
    speaking: Boolean,
    statusText: String,
    onMic: () -> Unit
) {
    val context = LocalContext.current
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onMic()
    }
    Surface(color = Color(0xFF040D1D), tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                statusText,
                color = if (listening) BkColors.Emerald else BkColors.TextSecondary,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            FilledIconButton(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) onMic() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                enabled = hasKey && !busy,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (listening) BkColors.Emerald else BkColors.Cyan,
                    contentColor = BkColors.Void
                ),
                modifier = Modifier.size(52.dp)
            ) {
                Icon(
                    if (listening || speaking) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = if (listening || speaking) "หยุด" else "พูดกับ BK"
                )
            }
        }
    }
}
