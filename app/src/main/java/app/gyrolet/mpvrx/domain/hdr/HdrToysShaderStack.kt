/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.gyrolet.mpvrx.domain.hdr

/** Abstraction over the running player's shader pipeline so the domain layer stays UI-free. */
interface MpvShaderRuntime {
  fun command(vararg args: String)

  fun getPropertyString(property: String): String?

  fun setPropertyString(
    property: String,
    value: String,
  )
}

/**
 * The active mpv list is authoritative; issue no remove/set commands when HDR Toys is absent.
 * Only remove bundled paths (including old versions under the bundled config directory), not a
 * similarly named shader elsewhere or other Anime4K/Ambient/user programs in the same list.
 */
internal fun clearActiveHdrToysShaders(runtime: MpvShaderRuntime, shaderRoot: String) {
  val active =
    (runtime.getPropertyString("glsl-shaders") ?: runtime.getPropertyString("options/glsl-shaders"))
      ?.takeIf { it.isNotBlank() } ?: return
  val absolutePrefix = "${shaderRoot.trimEnd('/')}/hdr-toys/"
  val managed =
    active.split(':').map(String::trim).filter { path ->
      path.startsWith("~~/shaders/hdr-toys/") || path.startsWith(absolutePrefix)
    }
  // Remove the exact active entries instead of rewriting the whole list (which can rebuild the
  // renderer and lose other shaders' ordering). mpv change-list handles each value literally.
  managed.asReversed().distinct().forEach { path ->
    val _ = runCatching { runtime.command("change-list", "glsl-shaders", "remove", path) }
  }
}
