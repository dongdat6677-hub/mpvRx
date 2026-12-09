/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web


import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.key
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.gyrolet.mpvrx.preferences.WebBrowserPreferences
import app.gyrolet.mpvrx.preferences.AppearancePreferences
import app.gyrolet.mpvrx.preferences.preference.collectAsState
import app.gyrolet.mpvrx.presentation.Screen
import app.gyrolet.mpvrx.presentation.components.LiquidGlassSurface
import app.gyrolet.mpvrx.presentation.components.captureLiquidGlassBackdrop
import app.gyrolet.mpvrx.presentation.components.rememberLiquidGlassBackdrop
import app.gyrolet.mpvrx.presentation.components.AppTextField
import app.gyrolet.mpvrx.ui.browser.web.engine.BrowserSessionManager
import app.gyrolet.mpvrx.ui.browser.web.engine.BrowserExtensionManager
import app.gyrolet.mpvrx.ui.browser.web.engine.ExtensionPromptKind
import app.gyrolet.mpvrx.utils.media.MediaUtils
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.gyrolet.mpvrx.ui.icons.Icon
import app.gyrolet.mpvrx.ui.icons.Icons
import app.gyrolet.mpvrx.ui.utils.LocalBackStack
import app.gyrolet.mpvrx.ui.utils.NavigationBackHandler
import app.gyrolet.mpvrx.ui.utils.popSafely
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.collect
import org.koin.compose.koinInject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

@Serializable
object WebBrowserScreen : Screen {
    @Composable
    override fun Content() {
        WebBrowserContent()
    }
}

@Composable
private fun WebBrowserContent() {
    val sessionManager = koinInject<BrowserSessionManager>()
    val extensionManager = koinInject<BrowserExtensionManager>()
    val extensionState = extensionManager.state
    val extensionPrompt = extensionManager.pendingPrompt
    val preferences = koinInject<WebBrowserPreferences>()
    var showExtensionDialog by remember { mutableStateOf(false) }

    val backStack = LocalBackStack.current
    val focusManager = LocalFocusManager.current

    val isTopScreen = backStack.lastOrNull() == WebBrowserScreen

    LaunchedEffect(extensionManager, isTopScreen) {
        if (isTopScreen) extensionManager.refresh()
    }

    var tabIds by remember(sessionManager) {
        mutableStateOf(sessionManager.getTabIds().ifEmpty {
            listOf(DEFAULT_TAB_ID)
        })
    }

    var selectedTabId by remember(sessionManager) {
        mutableStateOf(
            sessionManager.getSelectedTabId(tabIds.first()),
        )
    }

    LaunchedEffect(sessionManager, selectedTabId) {
        sessionManager.setSelectedTabId(selectedTabId)
    }

    val session = remember(sessionManager, selectedTabId) {
        sessionManager.getSession(selectedTabId)
            ?: sessionManager.createSession(
                tabId = selectedTabId,
                privateMode = false,
                javaScriptEnabled = preferences.javaScriptEnabled.get(),
                desktopMode = preferences.desktopMode.get(),
                blockPopups = preferences.blockPopups.get(),
            )
    }

    val tabState = requireNotNull(
        sessionManager.getTabState(selectedTabId),
    ) {
        "BrowserTabState was not created for the selected tab."
    }

    val context = LocalContext.current

    LaunchedEffect(tabState, context) {
        tabState.refreshMicrophonePermission(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        tabState.refreshMicrophonePermission(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var launchedAndroidRequestId by remember(tabState) {
        mutableStateOf<Long?>(null)
    }

    val browserPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val completedRequestId = launchedAndroidRequestId
        launchedAndroidRequestId = null
        if (completedRequestId != null) {
            tabState.permissionController.resolveAndroidPermission(
                completedRequestId,
                granted,
            )
        }
    }

    val androidPermissionRequest = tabState.permissionController.activeAndroidRequest
    LaunchedEffect(
        androidPermissionRequest?.id,
        isTopScreen,
        launchedAndroidRequestId,
    ) {
        val request = androidPermissionRequest ?: return@LaunchedEffect
        if (!isTopScreen || launchedAndroidRequestId != null) {
            return@LaunchedEffect
        }

        val alreadyGranted =
            (request.permission == Manifest.permission.POST_NOTIFICATIONS &&
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) ||
                ContextCompat.checkSelfPermission(context, request.permission) ==
                PackageManager.PERMISSION_GRANTED

        if (alreadyGranted) {
            tabState.permissionController.resolveAndroidPermission(request.id, true)
        } else {
            launchedAndroidRequestId = request.id
            browserPermissionLauncher.launch(request.permission)
        }
    }

    val websitePermissionPrompt = tabState.permissionController.activePrompt
    var address by remember(selectedTabId) {
        mutableStateOf(tabState.url)
    }

    LaunchedEffect(session, selectedTabId) {
        if (!sessionManager.hasSavedSessionState(selectedTabId) &&
            tabState.url.isBlank()
        ) {
            tabState.loadUrl(preferences.homePage.get())
        }
    }

    LaunchedEffect(tabState) {
        preferences.blockPopups.changes().collect { enabled ->
            tabState.setBlockPopups(enabled)
        }
    }

    LaunchedEffect(sessionManager) {
        sessionManager.setJavaScriptEnabled(preferences.javaScriptEnabled.get())
        preferences.javaScriptEnabled.changes().collect { enabled ->
            sessionManager.setJavaScriptEnabled(enabled)
        }
    }

    LaunchedEffect(sessionManager) {
        sessionManager.setDesktopMode(preferences.desktopMode.get())
        preferences.desktopMode.changes().collect { enabled ->
            sessionManager.setDesktopMode(enabled)
        }
    }

    LaunchedEffect(selectedTabId, tabState.url) {
        address = tabState.url
    }

    fun createNewTab() {
        val newId = "web-browser-${java.util.UUID.randomUUID()}"
        tabIds = tabIds + newId
        selectedTabId = newId
        address = ""
    }

    fun closeTab(tabId: String) {
        val index = tabIds.indexOf(tabId)
        if (index < 0) return

        sessionManager.closeSession(tabId)
        val remaining = tabIds.filterNot { it == tabId }

        if (remaining.isEmpty()) {
            val newId = "web-browser-${java.util.UUID.randomUUID()}"
            tabIds = listOf(newId)
            selectedTabId = newId
        } else {
            tabIds = remaining
            if (selectedTabId == tabId) {
                selectedTabId = remaining.getOrNull(index - 1)
                    ?: remaining.first()
            }
        }
    }

    fun navigateToAddress() {
        val target = resolveBrowserAddress(
            address,
            preferences.searchEngineUrl.get(),
        )
        if (target.isNotEmpty()) {
            tabState.loadUrl(target)
            focusManager.clearFocus()
        }
    }

    NavigationBackHandler(enabled = isTopScreen) {
        if (tabState.canGoBack) {
            tabState.goBack()
        } else {
            backStack.popSafely()
        }
    }

    LifecycleResumeEffect(session, selectedTabId, isTopScreen) {
        if (isTopScreen) {
            sessionManager.setTabActive(selectedTabId, true)
            sessionManager.setTabFocused(selectedTabId, true)
        }

        onPauseOrDispose {
            if (isTopScreen) {
                sessionManager.setTabFocused(selectedTabId, false)
                sessionManager.setTabActive(selectedTabId, false)
            }
        }
    }

    DisposableEffect(tabState) {
        onDispose {
            tabState.cancelPendingPermissions()
        }
    }

    if (isTopScreen) {
        websitePermissionPrompt?.let { prompt ->
            AlertDialog(
                onDismissRequest = {
                    tabState.permissionController.dismiss(prompt.id)
                },
                title = {
                    Text("Yêu cầu quyền từ trang web")
                },
                text = {
                    Text(
                        "${prompt.origin} muốn sử dụng ${prompt.kind.displayName}.",
                        modifier = Modifier.onGloballyPositioned {
                            tabState.permissionController.notifyPromptShown(prompt.id)
                        },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            tabState.permissionController.resolve(prompt.id, true)
                        },
                    ) {
                        Text("Cho phép")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            tabState.permissionController.resolve(prompt.id, false)
                        },
                    ) {
                        Text("Chặn")
                    }
                },
            )
        }
    }

    if (isTopScreen && showExtensionDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!extensionState.busy) showExtensionDialog = false
            },
            title = {
                Text("uBlock Origin")
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        when {
                            extensionState.busy -> "Đang xử lý..."
                            extensionState.installed && extensionState.enabled ->
                                "Đã cài đặt và đang bật."
                            extensionState.installed ->
                                "Đã cài đặt nhưng đang tắt."
                            else -> "Chưa cài đặt."
                        }
                    )
                    extensionState.error?.let { error ->
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                Row {
                    if (extensionState.installed) {
                        TextButton(
                            enabled = !extensionState.busy,
                            onClick = {
                                extensionManager.setEnabled(!extensionState.enabled)
                            },
                        ) {
                            Text(if (extensionState.enabled) "Tắt" else "Bật")
                        }

                        TextButton(
                            enabled = !extensionState.busy,
                            onClick = { extensionManager.uninstall() },
                        ) {
                            Text("Gỡ")
                        }
                    } else {
                        TextButton(
                            enabled = !extensionState.busy,
                            onClick = {
                                extensionManager.install(
                                    "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
                                )
                            },
                        ) {
                            Text("Cài đặt")
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showExtensionDialog = false },
                    enabled = !extensionState.busy,
                ) {
                    Text("Đóng")
                }
            },
        )
    }

    if (isTopScreen) {
        val prompt = extensionManager.pendingPrompt
        if (prompt != null) {
            AlertDialog(
                onDismissRequest = {
                    extensionManager.resolvePrompt(false)
                },
                title = {
                    Text(
                        when (prompt.kind) {
                            ExtensionPromptKind.INSTALL -> "Cài đặt extension"
                            ExtensionPromptKind.UPDATE -> "Cập nhật quyền extension"
                            ExtensionPromptKind.OPTIONAL -> "Yêu cầu quyền bổ sung"
                        }
                    )
                },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(prompt.name)
                        if (prompt.permissions.isNotEmpty()) {
                            Text("Quyền:")
                            prompt.permissions.forEach { Text("• $it") }
                        }
                        if (prompt.origins.isNotEmpty()) {
                            Text("Quyền truy cập website:")
                            prompt.origins.forEach { Text("• $it") }
                        }
                        if (prompt.dataCollectionPermissions.isNotEmpty()) {
                            Text("Quyền thu thập dữ liệu:")
                            prompt.dataCollectionPermissions.forEach {
                                Text("• $it")
                            }
                            Text(
                                "Quyền thu thập dữ liệu sẽ luôn bị từ chối.",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            extensionManager.resolvePrompt(true)
                        },
                    ) {
                        Text("Cho phép")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            extensionManager.resolvePrompt(false)
                        },
                    ) {
                        Text("Từ chối")
                    }
                },
            )
        }
    }

    val appearancePreferences = koinInject<AppearancePreferences>()
    val liquidGlassEnabled by appearancePreferences.liquidGlassEnabled.collectAsState()
    val browserGlassBackdrop = rememberLiquidGlassBackdrop()
        .takeIf { liquidGlassEnabled }

    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        LiquidGlassSurface(
            shape = RoundedCornerShape(28.dp),
            cornerRadius = 28.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            glassColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.30f),
            fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            backdrop = browserGlassBackdrop,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tabIds.toList().forEach { id ->
                        val state = sessionManager.getTabState(id)
                        val label = state?.title
                            ?.takeIf { it.isNotBlank() }
                            ?: state?.url
                                ?.takeIf { it.isNotBlank() }
                            ?: "Tab ${tabIds.indexOf(id) + 1}"

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.background(
                                if (id == selectedTabId) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                RoundedCornerShape(20.dp),
                            ),
                        ) {
                            TextButton(
                                onClick = {
                                    selectedTabId = id
                                },
                            ) {
                                Text(
                                    text = label,
                                    maxLines = 1,
                                )
                            }

                            TextButton(
                                onClick = {
                                    closeTab(id)
                                },
                            ) {
                                Text("×")
                            }
                        }
                    }

                    TextButton(
                        onClick = { createNewTab() },
                    ) {
                        Text("+")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = {
                            tabState.loadUrl(preferences.homePage.get())
                            focusManager.clearFocus()
                        },
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.RoundedFilled.Home,
                            contentDescription = "Home",
                        )
                    }

                    AppTextField(
                        value = address,
                        onValueChange = { address = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = {
                            androidx.compose.material3.Text("Search or enter address")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.RoundedFilled.Search,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        trailingIcon = {
                            if (address.isNotEmpty()) {
                                IconButton(
                                    onClick = { address = "" },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.RoundedFilled.Close,
                                        contentDescription = "Clear address",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(
                            onGo = { navigateToAddress() },
                        ),
                        shape = RoundedCornerShape(24.dp),
                    )

                    IconButton(
                        onClick = {
                            if (tabState.isLoading) {
                                tabState.stop()
                            } else if (tabState.url.isNotBlank()) {
                                tabState.reload()
                            } else {
                                tabState.loadUrl(preferences.homePage.get())
                            }
                        },
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = if (tabState.isLoading) {
                                Icons.RoundedFilled.Close
                            } else {
                                Icons.RoundedFilled.Refresh
                            },
                            contentDescription = if (tabState.isLoading) {
                                "Stop loading"
                            } else {
                                "Reload"
                            },
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { tabState.goBack() },
                        enabled = tabState.canGoBack,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.RoundedFilled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }

                    IconButton(
                        onClick = { tabState.goForward() },
                        enabled = tabState.canGoForward,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.RoundedFilled.ArrowForward,
                            contentDescription = "Forward",
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    TextButton(
                        onClick = {
                            showExtensionDialog = true
                            extensionManager.refresh()
                        },
                        enabled = !extensionState.busy,
                    ) {
                        Text(
                            if (extensionState.installed) {
                                "uBlock ${if (extensionState.enabled) "ON" else "OFF"}"
                            } else {
                                "uBlock"
                            }
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    if (tabState.isLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(
                                    tabState.progress.coerceIn(0, 100) / 100f,
                                )
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }

                if (tabState.detectedStreams.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "Luồng media (${tabState.detectedStreams.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        tabState.detectedStreams.take(3).forEach { stream ->
                            Text(
                                text = "${stream.type} · ${
                                    stream.pageTitle.ifBlank { stream.url }
                                }",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        MediaUtils.playFile(
                                            source = stream.url,
                                            context = context,
                                            launchSource = "web_browser",
                                            title = stream.pageTitle.ifBlank { stream.url },
                                            headers = mapOf("Referer" to stream.pageUrl),
                                        )
                                    }
                                    .padding(vertical = 6.dp),
                                maxLines = 1,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

            }
        }

        key(selectedTabId) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .captureLiquidGlassBackdrop(browserGlassBackdrop),
            ) {
                AndroidView(
                    factory = { context ->
                        createGeckoView(context, session)
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { view ->
                        view.releaseSession()
                    },
                )
            }
        }
    }
}

private fun resolveBrowserAddress(
    input: String,
    searchEngineUrl: String,
): String {
    val value = input.trim()
    if (value.isEmpty()) return ""

    val hasWhitespace = value.any(Char::isWhitespace)

    if (!hasWhitespace) {
        if (
            value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true) ||
            value.startsWith("about:", ignoreCase = true) ||
            value.startsWith("file:", ignoreCase = true) ||
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(value)
        ) {
            return value
        }

        if (
            value.contains('.') ||
            value.equals("localhost", ignoreCase = true) ||
            value.startsWith("localhost:", ignoreCase = true)
        ) {
            return "https://$value"
        }
    }

    val encodedQuery = Uri.encode(value)
    val template = searchEngineUrl.trim()

    return if (
        template.startsWith("https://", ignoreCase = true) &&
        template.contains("{query}")
    ) {
        template.replace("{query}", encodedQuery)
    } else {
        "https://www.google.com/search?q=$encodedQuery"
    }
}

private fun createGeckoView(
    context: Context,
    session: GeckoSession,
): GeckoView {
    return GeckoView(context).apply {
        setSession(session)
    }
}

private const val DEFAULT_TAB_ID = "web-browser-default"
