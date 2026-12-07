/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.gyrolet.mpvrx.ui.preferences

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.gyrolet.mpvrx.R
import app.gyrolet.mpvrx.preferences.WebBrowserPreferences
import app.gyrolet.mpvrx.preferences.preference.collectAsState
import app.gyrolet.mpvrx.ui.preferences.components.AppTextFieldPreference
import app.gyrolet.mpvrx.ui.preferences.components.SwitchPreference
import app.gyrolet.mpvrx.ui.tv.tvContentFocus
import app.gyrolet.mpvrx.ui.utils.LocalBackStack
import app.gyrolet.mpvrx.ui.utils.popSafely
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject

@Serializable
object WebBrowserPreferencesScreen : ScrollableSettingsScreen {

    @Composable
    override fun Content() {
        val backStack = LocalBackStack.current
        val preferences = koinInject<WebBrowserPreferences>()

        val homePage by preferences.homePage.collectAsState()
        val searchEngineUrl by preferences.searchEngineUrl.collectAsState()
        val javaScriptEnabled by preferences.javaScriptEnabled.collectAsState()
        val blockPopups by preferences.blockPopups.collectAsState()
        val desktopMode by preferences.desktopMode.collectAsState()

        Scaffold(
            contentWindowInsets = settingsContentWindowInsets(),
            topBar = {
                SettingsTopAppBar(
                    title = stringResource(R.string.web_browser_settings_title),
                    onBack = { backStack.popSafely() },
                )
            },
        ) { padding ->
            ProvideExpressivePreferenceLocals {
                val (settingsListState, settingsHighlight) =
                    rememberSettingsSearchList(
                        WebBrowserPreferencesScreen,
                        MaterialTheme.colorScheme.primary,
                    )

                LazyColumn(
                    state = settingsListState,
                    contentPadding = settingsContentPadding(
                        PaddingValues(bottom = 24.dp)
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .tvContentFocus()
                        .padding(padding)
                        .then(settingsHighlight),
                ) {
                    item(key = "browser_general_header") {
                        PreferenceSectionHeader(
                            position = PreferenceSectionPosition.First,
                            title = stringResource(
                                R.string.web_browser_general
                            ),
                            modifier = Modifier.settingsSearchTarget(
                                R.string.web_browser_homepage_title
                            ),
                        )
                    }

                    item(key = "browser_homepage") {
                        PreferenceCard {
                            AppTextFieldPreference(
                                modifier = Modifier.settingsSearchTarget(
                                    R.string.web_browser_homepage_title
                                ),
                                value = homePage,
                                onValueChange = preferences.homePage::set,
                                textToValue = { it.trim() },
                                title = {
                                    Text(
                                        stringResource(
                                            R.string.web_browser_homepage_title
                                        )
                                    )
                                },
                                summary = {
                                    Text(
                                        homePage,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                textField = { value, onValueChange, _ ->
                                    TextField(
                                        value = value,
                                        onValueChange = onValueChange,
                                        modifier = Modifier.fillMaxWidth(),
                                        placeholder = {
                                            Text("https://www.google.com/")
                                        },
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Uri
                                        ),
                                        singleLine = true,
                                    )
                                },
                            )
                        }
                    }

                    item(key = "browser_search_engine") {
                        PreferenceCard {
                            AppTextFieldPreference(
                                modifier = Modifier.settingsSearchTarget(
                                    R.string.web_browser_search_engine_title
                                ),
                                value = searchEngineUrl,
                                onValueChange = preferences.searchEngineUrl::set,
                                textToValue = { it.trim() },
                                title = {
                                    Text(stringResource(R.string.web_browser_search_engine_title))
                                },
                                summary = {
                                    Text(
                                        stringResource(R.string.web_browser_search_engine_summary),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                textField = { value, onValueChange, _ ->
                                    TextField(
                                        value = value,
                                        onValueChange = onValueChange,
                                        modifier = Modifier.fillMaxWidth(),
                                        placeholder = {
                                            Text("https://www.google.com/search?q={query}")
                                        },
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Uri
                                        ),
                                        singleLine = true,
                                    )
                                },
                            )
                        }
                    }

                    item(key = "browser_privacy_header") {
                        PreferenceSectionHeader(
                            position = PreferenceSectionPosition.Middle,
                            title = stringResource(
                                R.string.web_browser_privacy
                            ),
                            modifier = Modifier.settingsSearchTarget(
                                R.string.web_browser_block_popups_title
                            ),
                        )
                    }

                    item(key = "browser_block_popups") {
                        PreferenceCard {
                            SwitchPreference(
                                modifier = Modifier.settingsSearchTarget(
                                    R.string.web_browser_block_popups_title
                                ),
                                value = blockPopups,
                                onValueChange = preferences.blockPopups::set,
                                title = {
                                    Text(
                                        stringResource(
                                            R.string.web_browser_block_popups_title
                                        )
                                    )
                                },
                                summary = {
                                    Text(
                                        stringResource(
                                            R.string.web_browser_block_popups_summary
                                        )
                                    )
                                },
                            )
                        }
                    }

                    item(key = "browser_website_header") {
                        PreferenceSectionHeader(
                            position = PreferenceSectionPosition.Last,
                            title = stringResource(
                                R.string.web_browser_website
                            ),
                            modifier = Modifier.settingsSearchTarget(
                                R.string.web_browser_javascript_title
                            ),
                        )
                    }

                    item(key = "browser_website_settings") {
                        PreferenceCard {
                            SwitchPreference(
                                modifier = Modifier.settingsSearchTarget(
                                    R.string.web_browser_javascript_title
                                ),
                                value = javaScriptEnabled,
                                onValueChange = preferences.javaScriptEnabled::set,
                                title = {
                                    Text(
                                        stringResource(
                                            R.string.web_browser_javascript_title
                                        )
                                    )
                                },
                                summary = {
                                    Text(
                                        stringResource(
                                            R.string.web_browser_javascript_summary
                                        )
                                    )
                                },
                            )

                            SwitchPreference(
                                modifier = Modifier.settingsSearchTarget(
                                    R.string.web_browser_desktop_title
                                ),
                                value = desktopMode,
                                onValueChange = preferences.desktopMode::set,
                                title = {
                                    Text(
                                        stringResource(
                                            R.string.web_browser_desktop_title
                                        )
                                    )
                                },
                                summary = {
                                    Text(
                                        stringResource(
                                            R.string.web_browser_desktop_summary
                                        )
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
