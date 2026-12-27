/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.gyrolet.mpvrx.ui.player

/**
 * Tracks temporary HDR option changes for one native core. Capture each option before its first
 * actual change, after the selected profile, mpv.conf and any user settings have taken effect.
 * Release only options this controller changed; OFF with nothing to release performs no reads
 * or writes. Call under the playback native lock.
 */
internal class HdrOutputOptionState {
  private val originals = linkedMapOf<String, String>()

  fun reset() {
    originals.clear()
  }

  fun apply(
    requested: List<Pair<String, String>>,
    isOwned: (String) -> Boolean,
    read: (String) -> String?,
    write: (List<Pair<String, String>>) -> Unit,
  ) {
    val wanted = requested.toMap().filterKeys { !isOwned(it) }
    // A config-owned option is never restored or overwritten by the app.
    originals.keys.removeAll { isOwned(it) }
    if (wanted.isEmpty() && originals.isEmpty()) return

    val releasing = originals.keys.filter { it !in wanted }
    val changes = linkedMapOf<String, String>()

    for (name in releasing) {
      val previous = originals.getValue(name)
      val current = read(name) ?: continue
      if (current != previous) changes[name] = previous
    }
    for ((name, value) in wanted) {
      val current = read(name) ?: continue
      if (current != value) {
        // Retain the original even if the write throws or the renderer rejects it.
        originals.putIfAbsent(name, current)
        changes[name] = value
      }
    }
    if (changes.isNotEmpty()) write(changes.toList())

    // A native option may be temporarily unavailable or a write may be rejected. Do not lose
    // the saved value until we can verify it has actually been restored.
    for (name in releasing) {
      if (read(name) == originals[name]) originals.remove(name)
    }
  }
}
