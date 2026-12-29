/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.gyrolet.mpvrx.preferences

import app.gyrolet.mpvrx.preferences.preference.PreferenceStore

/**
 * Preferences for the standalone GeckoView-based web browser.
 *
 * Private browsing is session-scoped and is intentionally not persisted here.
 */
class WebBrowserPreferences(
  preferenceStore: PreferenceStore,
) {
  val homePage = preferenceStore.getString(
    "web_browser_home_page",
    "about:blank", // about:blank shows the built-in start page
  )

  /** One shortcut per line: name, a tab, then the address. */
  val shortcuts = preferenceStore.getString(
    "web_browser_shortcuts",
    listOf(
      "YouTube\thttps://m.youtube.com/",
      "Google\thttps://www.google.com/",
      "GitHub\thttps://github.com/",
      "X\thttps://x.com/",
      "Facebook\thttps://m.facebook.com/",
      "TikTok\thttps://www.tiktok.com/",
    ).joinToString("\n"),
  )

  val searchEngineUrl = preferenceStore.getString(
    "web_browser_search_engine_url",
    "https://www.google.com/search?q={query}",
  )

  val javaScriptEnabled = preferenceStore.getBoolean(
    "web_browser_javascript_enabled",
    true,
  )

  val blockPopups = preferenceStore.getBoolean(
    "web_browser_block_popups",
    true,
  )

  val desktopMode = preferenceStore.getBoolean(
    "web_browser_desktop_mode",
    false,
  )

  val edgeSide = preferenceStore.getString(
    "web_browser_edge_side",
    "right",
  )

  val edgePosition = preferenceStore.getFloat(
    "web_browser_edge_position",
    0.5f,
  )

  val sessionState = preferenceStore.getString(
    "web_browser_session_state",
    "",
  )
}
