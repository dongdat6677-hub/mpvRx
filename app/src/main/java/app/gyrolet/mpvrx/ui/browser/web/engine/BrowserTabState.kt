/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web.engine

import android.Manifest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession

data class DetectedMediaStream(
    val url: String,
    val type: String,
    val pageUrl: String,
    val pageTitle: String,
    val headers: Map<String, String> = emptyMap(),
    val sizeBytes: Long = 0,
)

data class DetectedSubtitle(val url: String, val label: String)

class BrowserTabState(
    private val session: GeckoSession,
    private var blockPopups: Boolean,
    private val onSessionStateChanged:
        (GeckoSession.SessionState) -> Unit = {},
) {
    val permissionController = BrowserPermissionController()
    private var currentPermissionOrigin = ""

    private val pendingAndroidCallbacks =
        mutableListOf<GeckoSession.PermissionDelegate.Callback>()

    private var pendingMicrophone:
        Pair<
            GeckoSession.PermissionDelegate.MediaSource,
            GeckoSession.PermissionDelegate.MediaCallback
        >? = null

    private var microphoneAndroidGranted = false

    fun refreshMicrophonePermission(granted: Boolean) {
        microphoneAndroidGranted = granted
    }

    fun setBlockPopups(enabled: Boolean) {
        blockPopups = enabled
    }

    var url by mutableStateOf("")
        private set

    var title by mutableStateOf("")
        private set

    var progress by mutableStateOf(0)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var canGoBack by mutableStateOf(false)
        private set

    var canGoForward by mutableStateOf(false)
        private set

    var detectedStreams by mutableStateOf<List<DetectedMediaStream>>(emptyList())
        private set

    fun addDetectedStream(stream: DetectedMediaStream) {
        val old = detectedStreams.firstOrNull { it.url == stream.url }
        if (old != null) {
            // Keep the report that carries the most request headers.
            if (stream.headers.size <= old.headers.size) return
            detectedStreams = detectedStreams.map { if (it.url == stream.url) stream else it }
            return
        }
        detectedStreams = (detectedStreams + stream).takeLast(60)
    }

    var detectedSubtitles by mutableStateOf<List<DetectedSubtitle>>(emptyList())
        private set

    fun addDetectedSubtitle(subtitle: DetectedSubtitle) {
        if (detectedSubtitles.any { it.url == subtitle.url }) return
        detectedSubtitles = (detectedSubtitles + subtitle).takeLast(8)
    }

    private fun clearDetectedStreams() {
        detectedStreams = emptyList()
        detectedSubtitles = emptyList()
    }

    private var media: org.mozilla.geckoview.MediaSession? = null

        fun pauseMedia() { media?.pause() }

    init {
        session.setMediaSessionDelegate(
            object : org.mozilla.geckoview.MediaSession.Delegate {
                override fun onActivated(
                    session: GeckoSession,
                    mediaSession: org.mozilla.geckoview.MediaSession,
                    ) { media = mediaSession }

                override fun onDeactivated(
                    session: GeckoSession,
                    mediaSession: org.mozilla.geckoview.MediaSession,
                    ) { media = null }
            },
        )
        session.setNavigationDelegate(
            object : GeckoSession.NavigationDelegate {
                override fun onLocationChange(
                    session: GeckoSession,
                    url: String?,
                    perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                    hasUserGesture: Boolean,
                ) {
                    val newUrl = url.orEmpty()
                    updatePermissionOrigin(newUrl)
                    if (this@BrowserTabState.url.substringBefore('#') != newUrl.substringBefore('#')) {
                        clearDetectedStreams()
                    }
                    this@BrowserTabState.url = newUrl
                }

                override fun onCanGoBack(
                    session: GeckoSession,
                    canGoBack: Boolean,
                ) {
                    this@BrowserTabState.canGoBack = canGoBack
                }

                override fun onCanGoForward(
                    session: GeckoSession,
                    canGoForward: Boolean,
                ) {
                    this@BrowserTabState.canGoForward = canGoForward
                }

                override fun onLoadRequest(
                    session: GeckoSession,
                    request: GeckoSession.NavigationDelegate.LoadRequest,
                ): GeckoResult<AllowOrDeny>? {
                    if (
                        blockPopups &&
                        request.target ==
                            GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW
                    ) {
                        return GeckoResult.deny()
                    }
                    return null
                }
            },
        )

        session.setProgressDelegate(
            object : GeckoSession.ProgressDelegate {
                override fun onPageStart(
                    session: GeckoSession,
                    url: String,
                ) {
                    updatePermissionOrigin(url)
                    isLoading = true
                    progress = 0
                }

                override fun onProgressChange(
                    session: GeckoSession,
                    progress: Int,
                ) {
                    this@BrowserTabState.progress =
                        progress.coerceIn(0, 100)
                }

                override fun onPageStop(
                    session: GeckoSession,
                    success: Boolean,
                ) {
                    isLoading = false
                    progress = if (success) 100 else progress
                }

                override fun onSessionStateChange(
                    session: GeckoSession,
                    sessionState: GeckoSession.SessionState,
                ) {
                    onSessionStateChanged(sessionState)
                }
            },
        )

        session.setContentDelegate(
            object : GeckoSession.ContentDelegate {
                override fun onTitleChange(
                    session: GeckoSession,
                    title: String?,
                ) {
                    this@BrowserTabState.title = title.orEmpty()
                }
            },
        )

        session.setPermissionDelegate(
            object : GeckoSession.PermissionDelegate {
                override fun onAndroidPermissionsRequest(
                    session: GeckoSession,
                    permissions: Array<String>?,
                    callback: GeckoSession.PermissionDelegate.Callback,
                ) {
                    val requested = permissions?.toSet()

                    if (requested != setOf(Manifest.permission.RECORD_AUDIO)) {
                        callback.reject()
                        return
                    }

                    when {
                        microphoneAndroidGranted -> callback.grant()
                        else -> pendingAndroidCallbacks.add(callback)
                    }
                }

                override fun onMediaPermissionRequest(
                    session: GeckoSession,
                    uri: String,
                    video: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                    audio: Array<GeckoSession.PermissionDelegate.MediaSource>?,
                    callback: GeckoSession.PermissionDelegate.MediaCallback,
                ) {
                    if (!video.isNullOrEmpty() || pendingMicrophone != null) {
                        callback.reject()
                        return
                    }

                    val microphone = audio
                        ?.firstOrNull {
                            it.source ==
                                GeckoSession.PermissionDelegate.MediaSource.SOURCE_MICROPHONE
                        }

                    if (microphone == null) {
                        callback.reject()
                        return
                    }

                    pendingMicrophone = microphone to callback

                    permissionController.request(
                        uri = uri,
                        kind = BrowserPermissionKind.MICROPHONE,
                        onDecision = { websiteGranted ->
                            if (!websiteGranted) {
                                rejectPendingMicrophone()
                            } else {
                                permissionController.requestAndroidPermission(
                                    kind = BrowserPermissionKind.MICROPHONE,
                                    permission = Manifest.permission.RECORD_AUDIO,
                                    onResult = ::resolveMicrophonePermission,
                                )
                            }
                        },
                    )
                }

                override fun onContentPermissionRequest(
                    session: GeckoSession,
                    perm: GeckoSession.PermissionDelegate.ContentPermission,
                ): GeckoResult<Int> {
                    val result = GeckoResult<Int>()


                    if (
                        perm.permission !=
                        GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION
                    ) {
                        result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                        return result
                    }

                    when (perm.value) {
                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW -> {
                            // Website approval is already stored by GeckoView.
                            // Re-check Android permission in case it was revoked.
                            permissionController.requestAndroidPermission(
                                kind = BrowserPermissionKind.NOTIFICATIONS,
                                permission = Manifest.permission.POST_NOTIFICATIONS,
                                onResult = { androidGranted ->
                                    result.complete(
                                        if (androidGranted) {
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                                        } else {
                                            GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                                        },
                                    )
                                },
                            )
                            return result
                        }

                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY -> {
                            result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                            return result
                        }

                        else -> Unit // VALUE_PROMPT: ask the user below.
                    }

                    permissionController.request(
                        uri = perm.uri,
                        kind = BrowserPermissionKind.NOTIFICATIONS,
                        onPromptShown = perm::notifyShown,
                        onDecision = { websiteGranted ->
                            if (!websiteGranted) {
                                result.complete(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
                            } else {
                                permissionController.requestAndroidPermission(
                                    kind = BrowserPermissionKind.NOTIFICATIONS,
                                    permission = Manifest.permission.POST_NOTIFICATIONS,
                                    onResult = { androidGranted ->
                                        result.complete(
                                            if (androidGranted) {
                                                GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
                                            } else {
                                                GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                                            },
                                        )
                                    },
                                )
                            }
                        },
                    )

                    return result
                }
            },
        )
    }

    private fun resolveMicrophonePermission(granted: Boolean) {
        microphoneAndroidGranted = granted

        val pending = pendingMicrophone
        pendingMicrophone = null

        if (granted && pending != null) {
            pending.second.grant(null, pending.first)
        } else {
            pending?.second?.reject()
        }

        val callbacks = pendingAndroidCallbacks.toList()
        pendingAndroidCallbacks.clear()

        callbacks.forEach { callback ->
            if (granted) callback.grant() else callback.reject()
        }
    }

    private fun rejectPendingMicrophone() {
        val pending = pendingMicrophone
        pendingMicrophone = null

        val callbacks = pendingAndroidCallbacks.toList()
        pendingAndroidCallbacks.clear()

        pending?.second?.reject()
        callbacks.forEach { it.reject() }
    }

    private fun updatePermissionOrigin(uri: String) {
        val newOrigin = permissionController.originOf(uri)
        if (currentPermissionOrigin.isNotEmpty() && currentPermissionOrigin != newOrigin) {
            cancelPendingPermissions()
        }
        currentPermissionOrigin = newOrigin
    }

    fun cancelPendingPermissions() {
        permissionController.cancelPending()
        // Cancellation caused by navigation or tab closure rejects pending callbacks only.
        rejectPendingMicrophone()
    }

    fun loadUrl(url: String) {
        val target = url.trim()
        if (target.isNotEmpty()) {
            session.loadUri(target)
        }
    }

    fun goBack() {
        if (canGoBack) {
            session.goBack()
        }
    }

    fun goForward() {
        if (canGoForward) {
            session.goForward()
        }
    }

    fun reload() {
        session.reload()
    }

    fun stop() {
        session.stop()
    }
}
