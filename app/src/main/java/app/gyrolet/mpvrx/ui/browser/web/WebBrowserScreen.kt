/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web






import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.key
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.gyrolet.mpvrx.preferences.WebBrowserPreferences
import app.gyrolet.mpvrx.preferences.preference.collectAsState
import app.gyrolet.mpvrx.presentation.Screen
import app.gyrolet.mpvrx.ui.browser.web.engine.BrowserSessionManager
import app.gyrolet.mpvrx.ui.browser.web.engine.BrowserExtensionManager
import app.gyrolet.mpvrx.ui.browser.web.engine.ExtensionPromptKind
import app.gyrolet.mpvrx.ui.browser.web.engine.youTubeStreamOf
import app.gyrolet.mpvrx.utils.media.MediaUtils
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.gyrolet.mpvrx.ui.icons.Icon
import app.gyrolet.mpvrx.ui.icons.Icons
import app.gyrolet.mpvrx.ui.utils.LocalBackStack
import app.gyrolet.mpvrx.ui.utils.NavigationBackHandler
import app.gyrolet.mpvrx.ui.utils.popSafely
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import app.gyrolet.mpvrx.ui.browser.web.components.AddShortcutDialog
import app.gyrolet.mpvrx.ui.browser.web.components.BrowserHome
import app.gyrolet.mpvrx.ui.browser.web.components.BrowserActionGrid
import app.gyrolet.mpvrx.ui.browser.web.components.BrowserAddressField
import app.gyrolet.mpvrx.ui.browser.web.components.BrowserStreamList
import app.gyrolet.mpvrx.ui.browser.web.components.BrowserTabList
import app.gyrolet.mpvrx.ui.browser.web.components.BrowserEdgeHandle
import app.gyrolet.mpvrx.ui.browser.web.components.MenuAction
import app.gyrolet.mpvrx.presentation.components.LiquidGlassSurface
import app.gyrolet.mpvrx.presentation.components.captureLiquidGlassBackdrop
import app.gyrolet.mpvrx.presentation.components.rememberLiquidGlassBackdrop
import app.gyrolet.mpvrx.preferences.AppearancePreferences
import app.gyrolet.mpvrx.utils.media.PlaybackSubtitleTrack
import androidx.compose.material3.LinearProgressIndicator
import app.gyrolet.mpvrx.ui.browser.web.components.Shortcut
import app.gyrolet.mpvrx.ui.browser.web.components.TabInfo
import app.gyrolet.mpvrx.ui.browser.web.components.copyText
import app.gyrolet.mpvrx.ui.browser.web.components.formatShortcuts
import app.gyrolet.mpvrx.ui.browser.web.components.parseShortcuts
import app.gyrolet.mpvrx.ui.browser.web.components.shareText
import app.gyrolet.mpvrx.ui.browser.web.engine.DetectedMediaStream
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.collect
import org.koin.compose.koinInject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.width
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

    var edgePanelVisible by remember { mutableStateOf(false) }
    var edgeSide by remember {
        mutableStateOf(preferences.edgeSide.get().let {
            if (it == "left") "left" else "right"
        })
    }
    var edgePosition by remember {
        mutableStateOf(preferences.edgePosition.get().coerceIn(0.08f, 0.92f))
    }

    fun moveEdgeHandle(delta: Float, availableHeight: Float) {
        if (availableHeight <= 0f) return
        edgePosition = (edgePosition + delta / availableHeight)
            .coerceIn(0.08f, 0.92f)
        preferences.edgePosition.set(edgePosition)
    }

    fun switchEdgeSide() {
        edgeSide = if (edgeSide == "left") "right" else "left"
        preferences.edgeSide.set(edgeSide)
    }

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
    val browserView = LocalView.current
    val browserActivity = remember(browserView) { browserView.context.findActivity() }

    DisposableEffect(browserActivity, browserView, isTopScreen) {
        val window = browserActivity?.window
        val controller = window?.let {
            WindowInsetsControllerCompat(it, browserView)
        }
        val wasStatusBarVisible = browserView.rootWindowInsets?.let {
            WindowInsetsCompat.toWindowInsetsCompat(it, browserView)
                .isVisible(WindowInsetsCompat.Type.statusBars())
        } ?: true

        if (isTopScreen) {
            controller?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.statusBars())
        }

        val focusListener =
            android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus && isTopScreen) {
                    controller?.hide(WindowInsetsCompat.Type.statusBars())
                }
            }

        browserView.viewTreeObserver
            .addOnWindowFocusChangeListener(focusListener)

        onDispose {
            if (browserView.viewTreeObserver.isAlive) {
                browserView.viewTreeObserver
                    .removeOnWindowFocusChangeListener(focusListener)
            }
            if (isTopScreen && wasStatusBarVisible) {
                controller?.show(WindowInsetsCompat.Type.statusBars())
            }
        }
    }

    LaunchedEffect(tabState, context) {
        tabState.refreshMicrophonePermission(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }

    var geckoView by remember { mutableStateOf<GeckoView?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        geckoView?.let { view ->
           view.releaseSession()
           view.setSession(session)
        }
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
            tabState.url.isBlank() && !isStartPage(preferences.homePage.get())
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
        edgePanelVisible = false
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
            edgePanelVisible = false
        }
    }

    NavigationBackHandler(enabled = isTopScreen) {
        if (edgePanelVisible) {
            edgePanelVisible = false
        } else if (tabState.canGoBack) {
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

    val appearancePreferences = koinInject<AppearancePreferences>()
    val liquidGlassEnabled by appearancePreferences.liquidGlassEnabled.collectAsState()
    val browserGlassBackdrop = rememberLiquidGlassBackdrop()
        .takeIf { liquidGlassEnabled }

    if (isTopScreen && showExtensionDialog) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {
                if (!extensionState.busy) showExtensionDialog = false
            },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
            ),
        ) {
            androidx.compose.material3.Surface(
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .widthIn(max = 420.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            "uBlock Origin",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            when {
                                extensionState.busy -> "Đang xử lý..."
                                extensionState.installed && extensionState.enabled ->
                                    "Đã cài đặt và đang bật."
                                extensionState.installed ->
                                    "Đã cài đặt nhưng đang tắt."
                                else -> "Chưa cài đặt."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    extensionState.error?.let { error ->
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    if (extensionState.busy) {
                        Text(
                            "Vui lòng chờ quá trình hoàn tất.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { showExtensionDialog = false },
                            enabled = !extensionState.busy,
                        ) {
                            Text("Đóng")
                        }

                        if (extensionState.installed) {
                            TextButton(
                                enabled = !extensionState.busy,
                                onClick = { extensionManager.uninstall() },
                            ) {
                                Text("Gỡ")
                            }

                            TextButton(
                                enabled = !extensionState.busy,
                                onClick = {
                                    extensionManager.setEnabled(!extensionState.enabled)
                                },
                            ) {
                                Text(if (extensionState.enabled) "Tắt" else "Bật")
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
                }
            }
        }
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

    val homePage = preferences.homePage.get()
    val onStartPage = tabState.url == "about:blank" ||
        (tabState.url.isBlank() && !sessionManager.hasSavedSessionState(selectedTabId))
    val shortcutText by preferences.shortcuts.collectAsState()
    val shortcuts = remember(shortcutText) { parseShortcuts(shortcutText) }
    var showAddShortcut by remember { mutableStateOf(false) }

    val youTube = youTubeStreamOf(tabState.url, tabState.title)
    val found = listOfNotNull(youTube) + sortStreams(tabState.detectedStreams)

    fun openUrl(url: String) {
        tabState.loadUrl(url)
        focusManager.clearFocus()
        edgePanelVisible = false
    }

    fun goHome() = openUrl(if (isStartPage(homePage)) "about:blank" else homePage)

        val actions = buildList {
            add(MenuAction("Quay lại", Icons.RoundedFilled.ArrowBack, tabState.canGoBack) {
                tabState.goBack(); edgePanelVisible = false
            })
            add(MenuAction("Tiến", Icons.RoundedFilled.ArrowForward, tabState.canGoForward) {
                tabState.goForward(); edgePanelVisible = false
            })
            add(MenuAction(
                if (tabState.isLoading) "Dừng" else "Tải lại",
                if (tabState.isLoading) Icons.RoundedFilled.Close else Icons.RoundedFilled.Refresh,
                !onStartPage,
            ) {
                if (tabState.isLoading) tabState.stop() else tabState.reload()
                edgePanelVisible = false
            })
            add(MenuAction("Trang chủ", Icons.RoundedFilled.Home) { goHome() })
            add(MenuAction("Thêm lối tắt", Icons.RoundedFilled.Star, !onStartPage) {
                val shortcut = Shortcut(tabState.title.ifBlank { tabState.url }, tabState.url)
                preferences.shortcuts.set(
                    formatShortcuts(shortcuts.filterNot { it.url == shortcut.url } + shortcut),
                )
                edgePanelVisible = false
            })
            add(MenuAction("Sao chép link", Icons.RoundedFilled.ContentCopy, !onStartPage) {
                copyText(context, tabState.url); edgePanelVisible = false
            })
            add(MenuAction("Chia sẻ", Icons.RoundedFilled.Share, !onStartPage) {
                shareText(context, tabState.url); edgePanelVisible = false
            })
            add(MenuAction(
                if (preferences.desktopMode.get()) "Chế độ di động" else "Chế độ máy tính",
                Icons.RoundedFilled.Language,
            ) {
                preferences.desktopMode.set(!preferences.desktopMode.get())
                if (!onStartPage) tabState.reload()
                edgePanelVisible = false
            })
            add(MenuAction(
                if (extensionState.installed && extensionState.enabled) "uBlock: bật" else "uBlock",
                Icons.RoundedFilled.Lock,
                !extensionState.busy,
            ) {
                edgePanelVisible = false
                showExtensionDialog = true
                extensionManager.refresh()
            })
            add(MenuAction("Thoát", Icons.RoundedFilled.Close) {
                edgePanelVisible = false
                backStack.popSafely()
            })
            add(MenuAction("Đổi cạnh", Icons.RoundedFilled.Flip) { switchEdgeSide() })
    }

    // yt-dlp can often resolve the page itself even when nothing was captured.
    val page = tabState.url.takeIf { it.startsWith("http") && youTube == null }?.let {
        DetectedMediaStream(it, "PAGE", it, tabState.title)
    }

    fun playStream(stream: DetectedMediaStream) {
        sessionManager.pauseAllMedia()
        // YouTube is resolved by yt-dlp, which brings its own headers and subtitles.
        val resolvedByYtdlp = stream.type == "YOUTUBE"
        val subtitles = if (resolvedByYtdlp) emptyList() else tabState.detectedSubtitles
        MediaUtils.playFile(
            source = stream.url,
            context = context,
            launchSource = "web_browser",
            title = stream.pageTitle.ifBlank { stream.url },
            headers = if (resolvedByYtdlp || stream.type == "PAGE") null
                      else mapOf("Referer" to stream.pageUrl) + stream.headers,
            subtitleTracks = subtitles.map {
                PlaybackSubtitleTrack(url = it.url, label = it.label, languageCode = "vi")
            },
            enabledSubtitles = listOfNotNull(subtitles.firstOrNull()?.let { Uri.parse(it.url) }),
        )
        edgePanelVisible = false
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val browserMaxHeight = maxHeight
        val browserMaxHeightPx = constraints.maxHeight.toFloat()

        key(selectedTabId) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .captureLiquidGlassBackdrop(browserGlassBackdrop, enabled = edgePanelVisible),
            ) {
                AndroidView(
                    factory = { context ->
                        createGeckoView(context, session).also { geckoView = it }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (onStartPage) {
                    BrowserHome(
                        shortcuts = shortcuts,
                        onOpen = { openUrl(it) },
                        onAdd = { showAddShortcut = true },
                        onRemove = { removed ->
                            preferences.shortcuts.set(formatShortcuts(shortcuts - removed))
                        },
                    ) {
                        BrowserAddressField(
                            address = if (address == "about:blank") "" else address,
                            onAddressChange = { address = it },
                            onGo = { navigateToAddress() },
                            onSearchEngine = { preferences.searchEngineUrl.set(it) },
                        )
                    }
                }
            }
        }

        if (tabState.isLoading) {
            LinearProgressIndicator(
                progress = { tabState.progress.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }

        if (edgePanelVisible) {
            Box(modifier = Modifier.fillMaxSize().clickable { edgePanelVisible = false })
        }

        AnimatedVisibility(
            visible = edgePanelVisible,
            enter = slideInHorizontally { width ->
                if (edgeSide == "left") -width else width
            } + fadeIn(),
            exit = slideOutHorizontally { width ->
                if (edgeSide == "left") -width else width
            } + fadeOut(),
            modifier = Modifier
                .align(if (edgeSide == "left") Alignment.CenterStart else Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(0.86f),
        ) {
            LiquidGlassSurface(
                shape = RoundedCornerShape(28.dp),
                cornerRadius = 28.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(6.dp),
                glassColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.22f),
                fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
                backdrop = browserGlassBackdrop,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(20.dp)
                            .pointerInput(edgeSide) {
                                var dragDistance = 0f
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { change, amount ->
                                        dragDistance += amount
                                        change.consume()
                                    },
                                    onDragEnd = {
                                        val outward = if (edgeSide == "left") {
                                            dragDistance < -60f
                                        } else {
                                            dragDistance > 60f
                                        }
                                        if (outward) edgePanelVisible = false
                                        dragDistance = 0f
                                    },
                                    onDragCancel = { dragDistance = 0f },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)),
                        )
                    }

                    BrowserAddressField(
                        address = if (address == "about:blank") "" else address,
                        onAddressChange = { address = it },
                        onGo = { navigateToAddress() },
                        onSearchEngine = { preferences.searchEngineUrl.set(it) },
                    )

                    BrowserActionGrid(actions)

                    Text(
                        "Luồng media (${found.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (tabState.detectedSubtitles.isNotEmpty()) {
                        Text(
                            "Đã tìm thấy phụ đề tiếng Việt (${tabState.detectedSubtitles.size})",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    BrowserStreamList(
                        streams = found + listOfNotNull(page),
                        onPlay = { playStream(it) },
                        onCopy = { copyText(context, it.url) },
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Tab (${tabIds.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { createNewTab() }) { Text("+ Tab mới") }
                    }
                    BrowserTabList(
                        tabs = tabIds.mapIndexed { index, id ->
                            val state = sessionManager.getTabState(id)
                            val url = state?.url.orEmpty().takeIf { it != "about:blank" }.orEmpty()
                            TabInfo(
                                id = id,
                                title = state?.title?.takeIf { it.isNotBlank() && it != "about:blank" }
                                    ?: url.ifBlank { "Tab ${index + 1}" },
                                selected = id == selectedTabId,
                            )
                        },
                        onSelect = { selectedTabId = it; edgePanelVisible = false },
                        onCloseTab = { closeTab(it) },
                    )
                }
            }
        }

        BrowserEdgeHandle(
            modifier = Modifier
                .align(if (edgeSide == "left") Alignment.CenterStart else Alignment.CenterEnd)
                .offset(y = browserMaxHeight * edgePosition - 44.dp),
            onOpen = { edgePanelVisible = true },
            onClose = { edgePanelVisible = false },
            onMove = { delta -> moveEdgeHandle(delta, browserMaxHeightPx) },
            isLeft = edgeSide == "left",
        )
    }

    if (isTopScreen && showAddShortcut) {
        AddShortcutDialog(
            onAdd = { name, input ->
                val url = resolveBrowserAddress(input, preferences.searchEngineUrl.get())
                if (url.isNotEmpty()) {
                    preferences.shortcuts.set(
                        formatShortcuts(shortcuts + Shortcut(name.ifBlank { input }, url)),
                    )
                }
                showAddShortcut = false
            },
            onDismiss = { showAddShortcut = false },
        )
    }
}

private fun isStartPage(url: String) = url.isBlank() || url == "about:blank"

/** Adaptive playlists first, then video files by size, then audio. */
private fun sortStreams(streams: List<DetectedMediaStream>) = streams.sortedWith(
    compareBy<DetectedMediaStream> {
        when (it.type) {
            "HLS", "DASH" -> 0
            "PROGRESSIVE" -> 1
            else -> 2
        }
    }.thenByDescending { it.sizeBytes },
)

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

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private const val DEFAULT_TAB_ID = "web-browser-default"
