/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web.engine

import android.Manifest
import android.net.Uri
import android.os.Looper
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class BrowserPermissionKind(val displayName: String) {
    MICROPHONE("microphone"),
    CAMERA("camera"),
    LOCATION("location"),
    NOTIFICATIONS("notifications"),
}

data class BrowserPermissionPrompt(
    val id: Long,
    val origin: String,
    val kind: BrowserPermissionKind,
)

data class BrowserAndroidPermissionRequest(
    val id: Long,
    val kind: BrowserPermissionKind,
    val permission: String,
)

/**
 * Coordinates website prompts and Android runtime permission requests
 * for one browser session. Website approval and Android approval are
 * deliberately represented as separate transactions.
 */
class BrowserPermissionController {
    var activePrompt by mutableStateOf<BrowserPermissionPrompt?>(null)
        private set

    var activeAndroidRequest by mutableStateOf<BrowserAndroidPermissionRequest?>(null)
        private set

    private var nextRequestId = 0L

    private var pendingWebsiteDecision: ((Boolean) -> Unit)? = null
    private var pendingPromptShown: (() -> Unit)? = null
    private var promptShown = false

    private var pendingAndroidDecision: ((Boolean) -> Unit)? = null

    @MainThread
    fun request(
        uri: String,
        kind: BrowserPermissionKind,
        onPromptShown: () -> Unit = {},
        onDecision: (Boolean) -> Unit,
    ) {
        checkMainThread()

        val origin = originOf(uri)
        if (
            origin.isBlank() ||
            activePrompt != null ||
            activeAndroidRequest != null
        ) {
            onDecision(false)
            return
        }

        activePrompt = BrowserPermissionPrompt(
            id = ++nextRequestId,
            origin = origin,
            kind = kind,
        )
        pendingWebsiteDecision = onDecision
        pendingPromptShown = onPromptShown
        promptShown = false
    }

    /** Called by the UI after the matching website dialog is displayed. */
    @MainThread
    fun notifyPromptShown(requestId: Long) {
        checkMainThread()

        if (activePrompt?.id != requestId || promptShown) return

        promptShown = true
        pendingPromptShown?.invoke()
    }

    @MainThread
    fun resolve(requestId: Long, granted: Boolean) {
        checkMainThread()

        if (activePrompt?.id != requestId) return

        val decision = pendingWebsiteDecision

        activePrompt = null
        pendingWebsiteDecision = null
        pendingPromptShown = null
        promptShown = false

        decision?.invoke(granted)
    }

    @MainThread
    fun dismiss(requestId: Long) {
        resolve(requestId, granted = false)
    }

    /**
     * Requests an Android runtime permission only after the website prompt
     * has been approved. The UI observes activeAndroidRequest and launches
     * its own Activity Result launcher.
     */
    @MainThread
    fun requestAndroidPermission(
        kind: BrowserPermissionKind,
        permission: String,
        onResult: (Boolean) -> Unit,
    ) {
        checkMainThread()

        if (activePrompt != null || activeAndroidRequest != null) {
            onResult(false)
            return
        }

        if (
            permission != Manifest.permission.RECORD_AUDIO &&
            permission != Manifest.permission.POST_NOTIFICATIONS
        ) {
            onResult(false)
            return
        }

        activeAndroidRequest = BrowserAndroidPermissionRequest(
            id = ++nextRequestId,
            kind = kind,
            permission = permission,
        )
        pendingAndroidDecision = onResult
    }

    @MainThread
    fun resolveAndroidPermission(requestId: Long, granted: Boolean) {
        checkMainThread()

        if (activeAndroidRequest?.id != requestId) return

        val decision = pendingAndroidDecision

        activeAndroidRequest = null
        pendingAndroidDecision = null

        decision?.invoke(granted)
    }

    @MainThread
    fun cancelPending() {
        checkMainThread()

        activePrompt?.let { prompt ->
            resolve(prompt.id, granted = false)
        }

        activeAndroidRequest?.let { request ->
            resolveAndroidPermission(request.id, granted = false)
        }
    }

    @MainThread
    fun originOf(uri: String): String {
        return runCatching {
            val parsed = Uri.parse(uri)
            val scheme = parsed.scheme?.lowercase() ?: return ""
            val host = parsed.host?.lowercase() ?: return ""

            val isSecureOrigin =
                scheme == "https" ||
                    (
                        scheme == "http" &&
                            host in setOf("localhost", "127.0.0.1", "::1")
                    )

            if (!isSecureOrigin) return ""

            val explicitPort = parsed.port
            val normalizedPort = when {
                scheme == "https" && explicitPort == 443 -> -1
                scheme == "http" && explicitPort == 80 -> -1
                else -> explicitPort
            }
            val formattedHost = if (host.contains(":") && !host.startsWith("[")) {
                "[$host]"
            } else {
                host
            }
            val port = if (normalizedPort != -1) ":$normalizedPort" else ""
            "$scheme://$formattedHost$port"
        }.getOrDefault("")
    }

    private fun checkMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "Browser permission requests must run on the main thread."
        }
    }
}
