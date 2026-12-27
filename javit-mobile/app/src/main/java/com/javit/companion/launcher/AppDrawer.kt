package com.javit.companion.launcher

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import com.javit.companion.ui.theme.BkColors
import com.javit.companion.ui.theme.BkCyberBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppDrawer(
    onClose: () -> Unit,
    initialQuery: String = "",
    favoritePackages: Set<String> = emptySet(),
    onToggleFavorite: (String) -> Unit = {}
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { installedApps(context) } }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BkCyberBackground {
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = BkColors.Cyan) },
                        placeholder = { Text("ค้นหาแอปในเครื่อง...", color = BkColors.TextSecondary) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "ปิด", tint = BkColors.Cyan)
                    }
                }
                Text(
                    "แตะเพื่อเปิดแอป  ·  กดค้างเพื่อปักหมุด ★ ไว้หน้าโฮม BK",
                    color = BkColors.TextSecondary,
                    fontSize = 11.sp
                )
                val shown = apps?.let { all ->
                    val filtered = if (query.isBlank()) all else matchApps(all, query) { it.label }
                    filtered.sortedByDescending { it.component.packageName in favoritePackages }
                }
                if (shown == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = BkColors.Cyan)
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(86.dp),
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(shown.orEmpty(), key = { it.component.flattenToString() }) { app ->
                        val isFav = app.component.packageName in favoritePackages
                        Column(
                            Modifier
                                .combinedClickable(
                                    onClick = { if (openApp(context, app)) onClose() },
                                    onLongClick = { onToggleFavorite(app.component.packageName) }
                                )
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box {
                                val bitmap = remember(app.component) { app.icon.toBitmap(96, 96).asImageBitmap() }
                                Image(bitmap, contentDescription = null, Modifier.size(52.dp))
                                if (isFav) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(BkColors.Void),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.Star,
                                            contentDescription = "ปักหมุดแล้ว",
                                            tint = BkColors.Amber,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                app.label,
                                color = BkColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = if (isFav) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}
