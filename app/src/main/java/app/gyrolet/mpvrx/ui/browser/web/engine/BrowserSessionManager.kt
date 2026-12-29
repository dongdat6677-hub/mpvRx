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
import app.gyrolet.mpvrx.preferences.preference.AndroidPreferenceStore
import app.gyrolet.mpvrx.preferences.WebBrowserPreferences
import org.json.JSONArray

/**
 * Owns GeckoSessions and their states belonging to browser tabs.
 *
 * All operations are restricted to the main thread.
 * A session remains alive when its tab is temporarily not visible.
 */
class BrowserSessionManager(
    private val runtimeManager: GeckoRuntimeManager,
    private val preferences: WebBrowserPreferences,
    private val preferenceStore: AndroidPreferenceStore,
) {
    private val sessions = LinkedHashMap<String, GeckoSession>()
    private val tabStates = LinkedHashMap<String, BrowserTabState>()
    private val savedStates = LinkedHashMap<String, String>()
    private val knownTabIds = LinkedHashSet<String>()

    private var selectedTabId: String? = null

    init {
        restoreSavedTabs()
    }

    private fun restoreSavedTabs() {
        val raw = preferences.sessionState.get()
        if (raw.isBlank()) return

        try {
            val json = JSONObject(raw)
            selectedTabId = json.optString("selected").takeIf {
                it.isNotBlank() && it != "null"
            }

            val tabs = json.optJSONArray("tabs") ?: JSONArray()
            for (i in 0 until tabs.length()) {
                val item = tabs.optJSONObject(i) ?: continue
                val id = item.optString("id")
                val state = item.optString("state")

                if (id.isBlank() || id == "null" || id != id.trim()) {
                    continue
                }

                knownTabIds.add(id)
                if (state.isNotBlank() && state != "null") {
                    savedStates[id] = state
                }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Unable to restore browser tabs.", error)
            savedStates.clear()
            knownTabIds.clear()
            selectedTabId = null
        }
    }

    private fun persistTabs() {
        try {
            val json = JSONObject()
            val tabs = JSONArray()

            val allTabIds = LinkedHashSet<String>().apply {
                addAll(knownTabIds)
                addAll(savedStates.keys)
                addAll(sessions.keys)
            }

            allTabIds.forEach { id ->
                tabs.put(
                    JSONObject()
                        .put("id", id)
                        .put("state", savedStates[id].orEmpty()),
                )
            }

            if (selectedTabId !in allTabIds) {
                selectedTabId = allTabIds.firstOrNull()
            }

            json.put("selected", selectedTabId)
            json.put("tabs", tabs)

            if (!preferenceStore.persistWebBrowserSessionState(json.toString())) {
                Log.e(TAG, "Unable to synchronously persist browser tabs.")
            }
        } catch (error: Exception) {
            Log.e(TAG, "Unable to persist browser tabs.", error)
        }
    }

    @MainThread
    fun getSelectedTabId(defaultId: String): String {
        checkMainThread()
        return selectedTabId
            ?.takeIf {
                it in knownTabIds || it in savedStates || it in sessions
            }
            ?: defaultId
    }

    @MainThread
    fun setSelectedTabId(tabId: String) {
        checkMainThread()
        knownTabIds.add(tabId)
        selectedTabId = tabId
        persistTabs()
    }

    private fun saveSessionState(
        tabId: String,
        state: GeckoSession.SessionState,
    ) {
        checkMainThread()

        // Ignore callbacks for tabs explicitly removed by the user.
        if (tabId !in knownTabIds) return

        val serializedState = state.toString()
        if (serializedState.isBlank()) return
        if (savedStates[tabId] == serializedState) return

        savedStates[tabId] = serializedState
        persistTabs()
    }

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

            val kind = payload.optString("type")
            if (kind != "media_found" && kind != "subtitle_found") {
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

            val tabId = sessions.entries
                .firstOrNull { it.value === sourceSession }
                ?.key ?: return null

            val state = tabStates[tabId] ?: return null

            if (kind == "subtitle_found") {
                val label = payload.optString("label").take(80).ifBlank { "Tiếng Việt" }
                state.addDetectedSubtitle(DetectedSubtitle(mediaUrl, label))
                return null
            }

            val mediaType = payload.optString("mediaType").uppercase()
            if (mediaType !in SUPPORTED_MEDIA_TYPES) {
                return null
            }

            val headers = LinkedHashMap<String, String>()
            payload.optJSONObject("headers")?.let { json ->
                json.keys().forEach { name ->
                    val value = json.optString(name)
                    if (HEADER_NAME.matches(name) && name.lowercase() !in BLOCKED_HEADERS &&
                        value.isNotBlank() && value.length < 8192 &&
                        value.none { it == '\r' || it == '\n' }
                    ) {
                        headers[name] = value
                    }
                }
            }

            state.addDetectedStream(
                DetectedMediaStream(
                    url = mediaUrl,
                    type = mediaType,
                    pageUrl = pageUrl,
                    pageTitle = payload.optString("pageTitle").ifBlank { state.title },
                    headers = headers,
                    sizeBytes = payload.optLong("size", 0),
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
            knownTabIds.add(tabId)
            persistTabs()

            val runtime = runtimeManager.getOrCreate()
            session.open(runtime)
            sessions[tabId] = session

            tabStates[tabId] = BrowserTabState(
                session = session,
                blockPopups = blockPopups,
                onSessionStateChanged = { state ->
                    saveSessionState(tabId, state)
                },
            )

            val savedState = savedStates[tabId]
            if (!savedState.isNullOrBlank()) {
                try {
                    val restored =
                        GeckoSession.SessionState.fromString(savedState)

                    if (restored != null) {
                        session.restoreState(restored)
                        Log.i(TAG, "Restored browser tab: $tabId")
                    } else {
                        Log.w(TAG, "Invalid saved state for tab: $tabId")
                        savedStates.remove(tabId)
                        persistTabs()
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Unable to restore tab: $tabId", error)
                    savedStates.remove(tabId)
                    persistTabs()
                }
            }

            if (tabId !in savedStates) {
                persistTabs()
            }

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
    fun getTabIds(): List<String> {
        checkMainThread()
        return (knownTabIds + savedStates.keys + sessions.keys).distinct()
    }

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
    fun hasSavedSessionState(tabId: String): Boolean {
        checkMainThread()
        return savedStates.containsKey(tabId)
    }

    fun getTabState(tabId: String): BrowserTabState? {
        checkMainThread()
        return tabStates[tabId]
    }

    @MainThread
    fun pauseAllMedia() {
        checkMainThread()
        tabStates.values.forEach { it.pauseMedia() }
    }

    @MainThread
    fun setTabActive(tabId: String, active: Boolean) {
        checkMainThread()
        sessions[tabId]?.let { session ->
            session.setActive(active)

            // Explicitly request a final session-state update when the tab
            // becomes inactive. The delegate persists the resulting state.
            if (!active) {
                session.flushSessionState()
            }
        }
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

        // Remove the tab from persistence before closing its session.
        knownTabIds.remove(tabId)
        savedStates.remove(tabId)

        sessions.remove(tabId)?.let { session ->
            if (session.isOpen) {
                session.close()
            }
        }
        if (selectedTabId == tabId) {
            selectedTabId = knownTabIds.firstOrNull()
        }
        persistTabs()
    }

    @MainThread
    fun closeAllSessions() {
        checkMainThread()

        tabStates.values.toList().forEach { state ->
            state.cancelPendingPermissions()
        }

        val activeSessions = sessions.values.toList()

        // Request state updates for every session before closing any session.
        activeSessions.forEach { session ->
            if (session.isOpen) {
                session.flushSessionState()
            }
        }

        activeSessions.forEach { session ->
            if (session.isOpen) {
                session.close()
            }
        }

        sessions.clear()
        tabStates.clear()
        persistTabs()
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
private val SUPPORTED_MEDIA_TYPES = setOf("HLS", "DASH", "PROGRESSIVE", "AUDIO")
private val HEADER_NAME = Regex("[A-Za-z0-9_-]+")

// These belong to one particular request and would break the player's own requests.
private val BLOCKED_HEADERS = setOf(
    "host", "connection", "content-length", "content-type", "range", "if-range",
    "if-modified-since", "if-none-match", "accept-encoding", "te", "priority",
)
