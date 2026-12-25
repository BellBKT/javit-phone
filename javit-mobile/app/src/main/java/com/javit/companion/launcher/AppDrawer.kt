package com.javit.companion.launcher

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AppDrawer(onClose: () -> Unit, initialQuery: String = "") {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { installedApps(context) } }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("ค้นหาแอป") }, singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onClose) { Text("ปิด") }
                }
                val shown = apps?.let { all -> if (query.isBlank()) all else matchApps(all, query) { it.label } }
                if (shown == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.fillMaxSize()) {
                    items(shown.orEmpty(), key = { it.component.flattenToString() }) { app ->
                        Column(
                            Modifier.clickable { if (openApp(context, app)) onClose() }.padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val bitmap = remember(app.component) { app.icon.toBitmap(96, 96).asImageBitmap() }
                            Image(bitmap, contentDescription = null, Modifier.size(52.dp))
                            Text(
                                app.label, fontSize = 12.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}
