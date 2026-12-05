/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package app.gyrolet.mpvrx.ui.browser.web.engine

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

enum class ExtensionPromptKind {
    INSTALL, UPDATE, OPTIONAL
}

data class BrowserExtensionPrompt(
    val name: String,
    val kind: ExtensionPromptKind,
    val permissions: List<String>,
    val origins: List<String>,
    val dataCollectionPermissions: List<String>,
)

data class BrowserExtensionState(
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
)

class BrowserExtensionManager(
    private val runtimeManager: GeckoRuntimeManager
) {
    companion object {
        const val UBLOCK_ORIGIN_ID = "uBlock0@raymondhill.net"
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    var state by mutableStateOf(BrowserExtensionState())
        private set

    var pendingPrompt by mutableStateOf<BrowserExtensionPrompt?>(null)
        private set

    private var installedExtension: WebExtension? = null
    private var resolvePending: ((Boolean) -> Unit)? = null

    private val promptDelegate =
        object : WebExtensionController.PromptDelegate {

            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                val result =
                    GeckoResult<WebExtension.PermissionPromptResponse>()

                requestPrompt(
                    extension,
                    ExtensionPromptKind.INSTALL,
                    permissions,
                    origins,
                    dataCollectionPermissions,
                ) { allowed ->
                    result.complete(
                        WebExtension.PermissionPromptResponse(
                            allowed,
                            false,
                            false,
                        )
                    )
                }

                return result
            }

            override fun onUpdatePrompt(
                extension: WebExtension,
                newPermissions: Array<String>,
                newOrigins: Array<String>,
                newDataCollectionPermissions: Array<String>,
            ): GeckoResult<AllowOrDeny> {
                val result = GeckoResult<AllowOrDeny>()

                requestPrompt(
                    extension,
                    ExtensionPromptKind.UPDATE,
                    newPermissions,
                    newOrigins,
                    newDataCollectionPermissions,
                ) { allowed ->
                    result.complete(
                        if (allowed) AllowOrDeny.ALLOW
                        else AllowOrDeny.DENY
                    )
                }

                return result
            }

            override fun onOptionalPrompt(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<AllowOrDeny> {
                val result = GeckoResult<AllowOrDeny>()

                requestPrompt(
                    extension,
                    ExtensionPromptKind.OPTIONAL,
                    permissions,
                    origins,
                    dataCollectionPermissions,
                ) { allowed ->
                    result.complete(
                        if (allowed) AllowOrDeny.ALLOW
                        else AllowOrDeny.DENY
                    )
                }

                return result
            }
        }

    init {
        runtimeManager.getOrCreate().webExtensionController
            .setPromptDelegate(promptDelegate)
    }

    private fun requestPrompt(
        extension: WebExtension,
        kind: ExtensionPromptKind,
        permissions: Array<String>,
        origins: Array<String>,
        dataPermissions: Array<String>,
        resolver: (Boolean) -> Unit,
    ) {
        mainHandler.post {
            if (resolvePending != null) {
                resolver(false)
                return@post
            }

            resolvePending = resolver
            pendingPrompt = BrowserExtensionPrompt(
                name = extension.metaData.name ?: extension.id,
                kind = kind,
                permissions = permissions.toList(),
                origins = origins.toList(),
                dataCollectionPermissions = dataPermissions.toList(),
            )
        }
    }

    fun resolvePrompt(allowed: Boolean) {
        val resolver = resolvePending ?: return
        resolvePending = null
        pendingPrompt = null
        resolver(allowed)
    }

    fun refresh() {
        state = state.copy(busy = true, error = null)

        runtimeManager.getOrCreate().webExtensionController
            .list()
            .accept({ extensions ->
                mainHandler.post {
                    installedExtension = extensions.orEmpty()
                        .firstOrNull { it.id == UBLOCK_ORIGIN_ID }

                    state = state.copy(
                        installed = installedExtension != null,
                        enabled = installedExtension?.metaData?.enabled == true,
                        busy = false,
                        error = null,
                    )
                }
            }, { error ->
                mainHandler.post {
                    state = state.copy(
                        busy = false,
                        error = error?.message
                            ?: "Không thể tải danh sách extension.",
                    )
                }
            })
    }

    fun install(uri: String) {
        if (state.busy || uri.isBlank()) return

        state = state.copy(busy = true, error = null)

        runtimeManager.getOrCreate().webExtensionController
            .install(uri)
            .accept({ extension ->
                mainHandler.post {
                    when {
                        extension == null -> {
                            state = state.copy(
                                busy = false,
                                error = "Không nhận được kết quả cài đặt extension.",
                            )
                        }

                        extension.id != UBLOCK_ORIGIN_ID -> {
                            runtimeManager.getOrCreate()
                                .webExtensionController
                                .uninstall(extension)
                                .accept({}, {})

                            state = state.copy(
                                busy = false,
                                error = "Extension ID không khớp với uBlock Origin chính thức.",
                            )
                        }

                        else -> {
                            installedExtension = extension
                            state = state.copy(
                                installed = true,
                                enabled = extension.metaData.enabled,
                                busy = false,
                                error = null,
                            )
                        }
                    }
                }
            }, { error ->
                mainHandler.post {
                    state = state.copy(
                        busy = false,
                        error = error?.message
                            ?: "Cài đặt uBlock Origin thất bại.",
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

        val controller =
            runtimeManager.getOrCreate().webExtensionController

        val result = if (enabled) {
            controller.enable(
                extension,
                WebExtensionController.EnableSource.USER,
            )
        } else {
            controller.disable(
                extension,
                WebExtensionController.EnableSource.USER,
            )
        }

        result.accept({ updated ->
            mainHandler.post {
                if (updated == null) {
                    state = state.copy(
                        busy = false,
                        error = "Không nhận được trạng thái extension sau khi thay đổi.",
                    )
                } else {
                    installedExtension = updated
                    state = state.copy(
                        installed = true,
                        enabled = updated.metaData.enabled,
                        busy = false,
                        error = null,
                    )
                }
            }
        }, { error ->
            mainHandler.post {
                state = state.copy(
                    busy = false,
                    error = error?.message
                        ?: "Không thể thay đổi trạng thái extension.",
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
                        error = error?.message ?: "Gỡ extension thất bại.",
                    )
                }
            })
    }
}
