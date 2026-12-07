/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web.engine

import androidx.annotation.MainThread
import android.os.Looper
import android.net.Uri
import android.os.Handler
import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension

/**
 * Owns GeckoSessions and their states belonging to browser tabs.
 *
 * All operations are restricted to the main thread.
 * A session remains alive when its tab is temporarily not visible.
 */
class BrowserSessionManager(
    private val runtimeManager: GeckoRuntimeManager,
) {
    private val sessions = LinkedHashMap<String, GeckoSession>()
    private val tabStates = LinkedHashMap<String, BrowserTabState>()

    private var streamDetector: WebExtension? = null
    private var streamDetectorInstallStarted = false

    private val mainHandler = Handler(Looper.getMainLooper())

    private val streamMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender,
        ): GeckoResult<Any>? {
            if (
                nativeApp != STREAM_NATIVE_APP ||
                sender.environmentType != WebExtension.MessageSender.ENV_TYPE_CONTENT_SCRIPT
            ) {
                return null
            }

            val sourceSession = sender.session ?: return null
            val payload = message as? JSONObject ?: return null

            if (payload.optString("type") != "media_found") {
                return null
            }

            val mediaUrl = payload.optString("url").trim()
            val mediaUri = Uri.parse(mediaUrl)
            if (
                mediaUri.scheme !in setOf("http", "https") ||
                mediaUri.host.isNullOrBlank()
            ) {
                return null
            }

            val pageUrl = sender.url
            val pageUri = Uri.parse(pageUrl)
            if (
                pageUri.scheme !in setOf("http", "https") ||
                pageUri.host.isNullOrBlank()
            ) {
                return null
            }

            val mediaType = payload.optString("mediaType").uppercase()
            if (mediaType !in SUPPORTED_MEDIA_TYPES) {
                return null
            }

            val tabId = sessions.entries
                .firstOrNull { it.value === sourceSession }
                ?.key ?: return null

            val state = tabStates[tabId] ?: return null

            state.addDetectedStream(
                DetectedMediaStream(
                    url = mediaUrl,
                    type = mediaType,
                    pageUrl = pageUrl,
                    pageTitle = payload.optString("pageTitle"),
                ),
            )
            return null
        }
    }

    @MainThread
    fun createSession(
        tabId: String,
        privateMode: Boolean,
        javaScriptEnabled: Boolean,
        desktopMode: Boolean,
        blockPopups: Boolean,
    ): GeckoSession {
        checkMainThread()
        require(tabId.isNotBlank()) { "Tab ID must not be blank." }
        check(tabId !in sessions) {
            "A session already exists for tab: $tabId"
        }

        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(privateMode)
            .allowJavascript(javaScriptEnabled)
            .userAgentMode(
                if (desktopMode) {
                    GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                },
            )
            .viewportMode(
                if (desktopMode) {
                    GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                } else {
                    GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                },
            )
            .build()

        return GeckoSession(settings).also { session ->
            val runtime = runtimeManager.getOrCreate()
            session.open(runtime)
            sessions[tabId] = session
            tabStates[tabId] = BrowserTabState(
                session = session,
                blockPopups = blockPopups,
            )
            ensureStreamDetector(runtime)
        }
    }

    private fun ensureStreamDetector(runtime: GeckoRuntime) {
        streamDetector?.let {
            sessions.values.forEach(::registerStreamDetector)
            return
        }

        if (streamDetectorInstallStarted) return
        streamDetectorInstallStarted = true

        runtime.webExtensionController
            .ensureBuiltIn(STREAM_DETECTOR_URI, STREAM_DETECTOR_ID)
            .accept(
                { extension ->
                    mainHandler.post {
                        streamDetector = extension
                        sessions.values.toList().forEach(::registerStreamDetector)
                        Log.i(TAG, "Media stream detector installed.")
                    }
                },
                { error ->
                    mainHandler.post {
                        streamDetectorInstallStarted = false
                        Log.e(TAG, "Unable to install media stream detector.", error)
                    }
                },
            )
    }

    private fun registerStreamDetector(session: GeckoSession) {
        val extension = streamDetector ?: return
        if (!session.isOpen) return

        session.webExtensionController.setMessageDelegate(
            extension,
            streamMessageDelegate,
            STREAM_NATIVE_APP,
        )
    }

    @MainThread
    fun getTabIds(): List<String> = sessions.keys.toList()

    @MainThread
    fun setJavaScriptEnabled(enabled: Boolean) {
        checkMainThread()
        sessions.values.forEach { session ->
            session.settings.setAllowJavascript(enabled)
        }
    }

    @MainThread
    fun setDesktopMode(enabled: Boolean) {
        checkMainThread()

        val userAgentMode = if (enabled) {
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        }

        val viewportMode = if (enabled) {
            GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }

        sessions.values.forEach { session ->
            session.settings.setUserAgentMode(userAgentMode)
            session.settings.setViewportMode(viewportMode)
        }
    }

    fun getSession(tabId: String): GeckoSession? {
        checkMainThread()
        return sessions[tabId]
    }

    @MainThread
    fun getTabState(tabId: String): BrowserTabState? {
        checkMainThread()
        return tabStates[tabId]
    }

    @MainThread
    fun setTabActive(tabId: String, active: Boolean) {
        checkMainThread()
        sessions[tabId]?.setActive(active)
    }

    @MainThread
    fun setTabFocused(tabId: String, focused: Boolean) {
        checkMainThread()
        sessions[tabId]?.setFocused(focused)
    }

    @MainThread
    fun closeSession(tabId: String) {
        checkMainThread()

        tabStates.remove(tabId)?.cancelPendingPermissions()

        sessions.remove(tabId)?.let { session ->
            if (session.isOpen) {
                session.close()
            }
        }
    }

    @MainThread
    fun closeAllSessions() {
        checkMainThread()

        tabStates.values.toList().forEach { state ->
            state.cancelPendingPermissions()
        }

        sessions.values.toList().forEach { session ->
            if (session.isOpen) {
                session.close()
            }
        }

        sessions.clear()
        tabStates.clear()
    }

    private fun checkMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "Browser sessions must be accessed from the main thread."
        }
    }
}

private const val TAG = "BrowserSessionManager"
private const val STREAM_DETECTOR_URI =
    "resource://android/assets/mpvrx_stream_detector/"
private const val STREAM_DETECTOR_ID = "mpvrx-stream-detector@mpvrx.local"
private const val STREAM_NATIVE_APP = "browser"
private val SUPPORTED_MEDIA_TYPES = setOf("HLS", "DASH", "PROGRESSIVE")
