/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.gyrolet.mpvrx.di

import app.gyrolet.mpvrx.ui.browser.web.engine.BrowserSessionManager
import app.gyrolet.mpvrx.ui.browser.web.engine.GeckoRuntimeManager
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val WebBrowserModule = module {
  single { GeckoRuntimeManager(androidContext()) }
  single { BrowserSessionManager(get(), get(), get()) }
  single { app.gyrolet.mpvrx.ui.browser.web.engine.BrowserExtensionManager(get()) }
}
