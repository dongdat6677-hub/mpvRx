/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gyrolet.mpvrx.presentation.components.AppTextField
import app.gyrolet.mpvrx.ui.browser.web.engine.DetectedMediaStream
import app.gyrolet.mpvrx.ui.icons.AppIcon
import app.gyrolet.mpvrx.ui.icons.Icon
import app.gyrolet.mpvrx.ui.icons.Icons

data class MenuAction(
    val label: String,
    val icon: AppIcon,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

data class TabInfo(val id: String, val title: String, val selected: Boolean)

fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("url", text))
}

fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}

private val SEARCH_ENGINES = listOf(
    "Google" to "https://www.google.com/search?q={query}",
    "DuckDuckGo" to "https://duckduckgo.com/?q={query}",
    "Bing" to "https://www.bing.com/search?q={query}",
    "YouTube" to "https://m.youtube.com/results?search_query={query}",
)

/** Search or address field with a search engine picker. */
@Composable
fun BrowserAddressField(
    address: String,
    onAddressChange: (String) -> Unit,
    onGo: () -> Unit,
    onSearchEngine: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var engines by remember { mutableStateOf(false) }

    AppTextField(
        value = address,
        onValueChange = onAddressChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        placeholder = { Text("Tìm kiếm") },
        leadingIcon = {
            Box {
                IconButton(onClick = { engines = true }) {
                    Icon(Icons.RoundedFilled.Search, contentDescription = "Công cụ tìm kiếm")
                }
                DropdownMenu(expanded = engines, onDismissRequest = { engines = false }) {
                    SEARCH_ENGINES.forEach { (name, template) ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = { onSearchEngine(template); engines = false },
                        )
                    }
                }
            }
        },
        trailingIcon = if (address.isNotEmpty()) {
            {
                IconButton(onClick = { onAddressChange("") }) {
                    Icon(Icons.RoundedFilled.Close, contentDescription = "Xoá")
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
    )
}

@Composable
fun BrowserActionGrid(actions: List<MenuAction>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            actions.chunked(4).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    row.forEach { action ->
                        val color = MaterialTheme.colorScheme.onSurface
                            .copy(alpha = if (action.enabled) 1f else 0.35f)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = action.enabled, onClick = action.onClick)
                                .padding(vertical = 8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(action.icon, contentDescription = null, tint = color)
                            }
                            Text(
                                action.label,
                                color = color,
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                            )
                        }
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
    }
}

@Composable
fun BrowserTabList(
    tabs: List<TabInfo>,
    onSelect: (String) -> Unit,
    onCloseTab: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tabs.forEach { tab ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        if (tab.selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)
                        },
                    )
                    .clickable { onSelect(tab.id) }
                    .padding(start = 14.dp),
            ) {
                Text(tab.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                IconButton(onClick = { onCloseTab(tab.id) }) {
                    Icon(Icons.RoundedFilled.Close, contentDescription = "Đóng tab")
                }
            }
        }
    }
}

@Composable
fun BrowserStreamList(
    streams: List<DetectedMediaStream>,
    onPlay: (DetectedMediaStream) -> Unit,
    onCopy: (DetectedMediaStream) -> Unit,
) {
    if (streams.isEmpty()) {
        Text(
            "Chưa bắt được luồng. Hãy bấm phát video trên trang rồi mở lại.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        streams.forEach { stream ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f))
                        .clickable { onPlay(stream) }
                        .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val size = if (stream.sizeBytes > 0 && stream.type != "HLS" && stream.type != "DASH") {
                            " · ${stream.sizeBytes / 1_048_576} MB"
                        } else {
                            ""
                        }
                        Text(
                            (if (stream.type == "PAGE") "CẢ TRANG (yt-dlp)" else stream.type) + size,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            stream.pageTitle.ifBlank { stream.url },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stream.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onCopy(stream) }) {
                        Icon(Icons.RoundedFilled.ContentCopy, contentDescription = "Sao chép link")
                    }
                    IconButton(onClick = { onPlay(stream) }) {
                        Icon(Icons.RoundedFilled.PlayArrow, contentDescription = "Phát")
                    }
                }
        }
    }
}
