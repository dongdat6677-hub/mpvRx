/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web.components

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gyrolet.mpvrx.ui.icons.Icon
import app.gyrolet.mpvrx.ui.icons.Icons

data class Shortcut(val name: String, val url: String)

fun parseShortcuts(text: String): List<Shortcut> =
    text.lines().mapNotNull { line ->
        val parts = line.split('\t', limit = 2)
        if (parts.size == 2 && parts[1].isNotBlank()) Shortcut(parts[0], parts[1]) else null
    }

fun formatShortcuts(shortcuts: List<Shortcut>): String =
    shortcuts.joinToString("\n") {
        it.name.replace('\t', ' ').replace('\n', ' ') + "\t" + it.url
    }

private val TILE_COLORS = listOf(
    Color(0xFFE53935), Color(0xFF8E24AA), Color(0xFF3949AB), Color(0xFF1E88E5),
    Color(0xFF00897B), Color(0xFF43A047), Color(0xFFF4511E), Color(0xFF6D4C41),
)

/** Start page: a dark canvas with the shortcuts near the thumb, above the search bar. */
@Composable
fun BrowserHome(
    shortcuts: List<Shortcut>,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: (Shortcut) -> Unit,
    searchField: @Composable () -> Unit,
) {
    var pendingRemoval by remember { mutableStateOf<Shortcut?>(null) }

    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(shortcuts) { shortcut ->
                ShortcutTile(
                    label = shortcut.name,
                    onClick = { onOpen(shortcut.url) },
                    onLongClick = { pendingRemoval = shortcut },
                ) {
                    val host = Uri.parse(shortcut.url).host.orEmpty()
                        .removePrefix("www.").removePrefix("m.")
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(TILE_COLORS[(host.hashCode() and 0x7fffffff) % TILE_COLORS.size]),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            (host.ifBlank { shortcut.name }).take(1).uppercase(),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
            item {
                ShortcutTile(label = "Thêm", onClick = onAdd, onLongClick = {}) {
                    Icon(Icons.RoundedFilled.Add, contentDescription = null, tint = Color.White)
                }
            }
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { searchField() }
        }
    }

    pendingRemoval?.let { shortcut ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Xoá lối tắt?") },
            text = { Text(shortcut.name) },
            confirmButton = {
                TextButton(onClick = { onRemove(shortcut); pendingRemoval = null }) { Text("Xoá") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) { Text("Huỷ") }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutTile(
    label: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF101216))
                .border(1.dp, Color(0xFF24272E), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) { icon() }
        Text(
            label,
            color = Color(0xFFA8AEBD),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun AddShortcutDialog(
    onAdd: (name: String, address: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Thêm lối tắt") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Tên") }, singleLine = true)
                OutlinedTextField(address, { address = it }, label = { Text("Địa chỉ") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(name.trim(), address.trim()) }, enabled = address.isNotBlank()) {
                Text("Thêm")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ") } },
    )
}
