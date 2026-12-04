package app.gyrolet.mpvrx.ui.browser.web.engine

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.WebExtension

data class BrowserExtensionState(
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null
)

/**
 * Manages browser extensions at GeckoRuntime scope.
 * The Stream Detector remains managed independently by BrowserSessionManager.
 */
class BrowserExtensionManager(
    private val runtimeManager: GeckoRuntimeManager
) {
    companion object {
        const val UBLOCK_ORIGIN_ID = "uBlock0@raymondhill.net"
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    var state by mutableStateOf(BrowserExtensionState())
        private set

    private var installedExtension: WebExtension? = null

    fun refresh() {
        state = state.copy(busy = true, error = null)

        runtimeManager.getOrCreate().webExtensionController
            .list()
            .accept({ extensions ->
                mainHandler.post {
                    installedExtension = extensions.firstOrNull {
                        it.id == UBLOCK_ORIGIN_ID
                    }
                    state = state.copy(
                        installed = installedExtension != null,
                        enabled = installedExtension?.enabled == true,
                        busy = false,
                        error = null
                    )
                }
            }, { error ->
                mainHandler.post {
                    state = state.copy(
                        busy = false,
                        error = error.message ?: "Không thể tải danh sách extension."
                    )
                }
            })
    }

    /**
     * uri must point to the official uBlock Origin XPI package.
     */
    fun install(uri: String) {
        if (state.busy || uri.isBlank()) return

        state = state.copy(busy = true, error = null)

        runtimeManager.getOrCreate().webExtensionController
            .install(uri)
            .accept({ extension ->
                mainHandler.post {
                    if (extension.id != UBLOCK_ORIGIN_ID) {
                        runtimeManager.getOrCreate().webExtensionController
                            .uninstall(extension)
                            .accept({}, {})
                        state = state.copy(
                            busy = false,
                            error = "Extension ID không khớp với uBlock Origin chính thức."
                        )
                    } else {
                        installedExtension = extension
                        state = state.copy(
                            installed = true,
                            enabled = true,
                            busy = false,
                            error = null
                        )
                    }
                }
            }, { error ->
                mainHandler.post {
                    state = state.copy(
                        busy = false,
                        error = error.message ?: "Cài đặt uBlock Origin thất bại."
                    )
                }
            })
    }

    fun setEnabled(enabled: Boolean) {
        if (state.busy) return

        val extension = installedExtension
        if (extension == null) {
            refresh()
            return
        }

        state = state.copy(busy = true, error = null)

        val controller = runtimeManager.getOrCreate().webExtensionController
        val result = if (enabled) {
            controller.enable(extension, org.mozilla.geckoview.WebExtensionController.EnableSource.USER)
        } else {
            controller.disable(extension, org.mozilla.geckoview.WebExtensionController.EnableSource.USER)
        }

        result.accept({ updated ->
            mainHandler.post {
                installedExtension = updated
                state = state.copy(
                    installed = true,
                    enabled = updated.enabled,
                    busy = false,
                    error = null
                )
            }
        }, { error ->
            mainHandler.post {
                state = state.copy(
                    busy = false,
                    error = error.message ?: "Không thể thay đổi trạng thái extension."
                )
            }
        })
    }

    fun uninstall() {
        if (state.busy) return

        val extension = installedExtension
        if (extension == null) {
            state = BrowserExtensionState()
            return
        }

        state = state.copy(busy = true, error = null)

        runtimeManager.getOrCreate().webExtensionController
            .uninstall(extension)
            .accept({
                mainHandler.post {
                    installedExtension = null
                    state = BrowserExtensionState()
                }
            }, { error ->
                mainHandler.post {
                    state = state.copy(
                        busy = false,
                        error = error.message ?: "Gỡ extension thất bại."
                    )
                }
            })
    }
}
