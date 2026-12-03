/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package app.gyrolet.mpvrx.ui.browser.web.engine

import androidx.annotation.MainThread
import android.content.Context
import android.os.Looper
import org.mozilla.geckoview.GeckoRuntime

/**
 * Owns the single GeckoRuntime for the lifetime of the main app process.
 *
 * The runtime is created lazily and must only be accessed on the main thread.
 */
class GeckoRuntimeManager(context: Context) {

  private val applicationContext = context.applicationContext

  @Volatile
  private var runtime: GeckoRuntime? = null

  @MainThread
  fun getOrCreate(): GeckoRuntime {
    checkMainThread()

    return runtime ?: synchronized(this) {
      runtime ?: GeckoRuntime.create(applicationContext).also {
        runtime = it
      }
    }
  }

  private fun checkMainThread() {
    check(Looper.myLooper() == Looper.getMainLooper()) {
      "GeckoRuntime must be accessed from the main thread."
    }
  }
}
