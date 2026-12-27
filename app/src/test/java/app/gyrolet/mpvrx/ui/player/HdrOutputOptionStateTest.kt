// SPDX-License-Identifier: AGPL-3.0-or-later
package app.gyrolet.mpvrx.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrOutputOptionStateTest {
  private class NativeOptions(initial: Map<String, String>) {
    val values = initial.toMutableMap()
    val owned = mutableSetOf<String>()
    val writes = mutableListOf<List<Pair<String, String>>>()
    var reads = 0
    var rejectWrites = false

    fun apply(state: HdrOutputOptionState, desired: List<Pair<String, String>>) {
      state.apply(
        requested = desired,
        isOwned = owned::contains,
        read = { name ->
          reads++
          values[name]
        },
        write = { changes ->
          writes += changes
          if (!rejectWrites) values.putAll(changes)
        },
      )
    }
  }

  private fun NativeOptions.applyMode(
    state: HdrOutputOptionState,
    mode: HdrScreenMode,
    nativePq: Boolean = false,
  ) = apply(state, hdrScreenOutputSettings(mode, nativePq = nativePq))

  @Test
  fun untouchedOffLeavesNativeFastProfileAndUserConfigAlone() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "no", "glsl-shader-opts" to "custom=1"))
    repeat(10) { native.applyMode(state, HdrScreenMode.OFF) }
    assertEquals(0, native.reads)
    assertTrue(native.writes.isEmpty())
    assertEquals("no", native.values["hdr-compute-peak"])
    assertEquals("custom=1", native.values["glsl-shader-opts"])
  }

  @Test
  fun nativePqKeepsHighlightCorrectionButNeverRequestsDynamicPeakDetection() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(
      mapOf(
        "hdr-compute-peak" to "no",
        "hdr-reference-white" to "auto",
        "target-peak" to "auto",
        "target-colorspace-hint-mode" to "source",
        "tone-mapping" to "auto",
      ),
    )
    native.applyMode(state, HdrScreenMode.OFF, nativePq = true)
    assertEquals("no", native.values["hdr-compute-peak"])
    assertEquals("auto", native.values["hdr-reference-white"])
    assertEquals("250", native.values["target-peak"])
    assertEquals("spline", native.values["tone-mapping"])
    assertFalse(native.writes.flatten().any { it.first == "hdr-compute-peak" })
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals("auto", native.values["target-peak"])
    assertEquals("auto", native.values["tone-mapping"])
    assertEquals("source", native.values["target-colorspace-hint-mode"])
  }

  @Test
  fun explicitLinearThenOffRestoresProfileAndCustomShaderOptions() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "no", "glsl-shader-opts" to "custom=1", "target-trc" to "auto"))
    val original = native.values.toMap()
    native.applyMode(state, HdrScreenMode.LINEAR)
    assertEquals("yes", native.values["hdr-compute-peak"])
    assertEquals("", native.values["glsl-shader-opts"])
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals(original, native.values)
    val reads = native.reads
    val writes = native.writes.size
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals(reads, native.reads)
    assertEquals(writes, native.writes.size)
  }

  @Test
  fun explicitToysAndLinearSwitchesRestoreOriginalHighQualityProfile() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "auto", "target-trc" to "auto", "target-peak" to "auto"))
    val original = native.values.toMap()
    native.applyMode(state, HdrScreenMode.LINEAR)
    assertEquals("yes", native.values["hdr-compute-peak"])
    native.applyMode(state, HdrScreenMode.BT_2100_PQ)
    assertEquals("no", native.values["hdr-compute-peak"])
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals(original, native.values)
  }

  @Test
  fun explicitHdrToNativePqReleasesPeakDetectionThenSdrReleasesTarget() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "no", "target-peak" to "auto", "target-trc" to "auto"))
    native.applyMode(state, HdrScreenMode.LINEAR)
    native.applyMode(state, HdrScreenMode.OFF, nativePq = true)
    assertEquals("no", native.values["hdr-compute-peak"])
    assertEquals("250", native.values["target-peak"])
    assertEquals("pq", native.values["target-trc"])
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals("auto", native.values["target-peak"])
    assertEquals("auto", native.values["target-trc"])
  }

  @Test
  fun sameModeDoesNotRewriteUnchangedOptions() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "no"))
    native.applyMode(state, HdrScreenMode.LINEAR)
    native.applyMode(state, HdrScreenMode.LINEAR)
    assertEquals(1, native.writes.size)
  }

  @Test
  fun ownershipIsNeverOverwrittenAndMissingOptionsRemainUntouched() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "no"))
    native.owned += "hdr-compute-peak"
    native.applyMode(state, HdrScreenMode.LINEAR)
    assertTrue(native.writes.isEmpty())
    assertEquals("no", native.values["hdr-compute-peak"])
    native.applyMode(state, HdrScreenMode.OFF)
    assertTrue(native.writes.isEmpty())
  }

  @Test
  fun newlyOwnedOptionIsNotRestoredOverUserControl() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "no"))
    native.applyMode(state, HdrScreenMode.LINEAR)
    native.owned += "hdr-compute-peak"
    native.values["hdr-compute-peak"] = "auto"
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals("auto", native.values["hdr-compute-peak"])
    assertEquals(1, native.writes.size)
  }

  @Test
  fun failedRestoreIsRetriedRatherThanForgettingTheOriginal() {
    val state = HdrOutputOptionState()
    val native = NativeOptions(mapOf("hdr-compute-peak" to "no"))
    native.applyMode(state, HdrScreenMode.LINEAR)
    native.rejectWrites = true
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals("yes", native.values["hdr-compute-peak"])
    native.rejectWrites = false
    native.applyMode(state, HdrScreenMode.OFF)
    assertEquals("no", native.values["hdr-compute-peak"])
  }

  @Test
  fun newCoreNeverRestoresPriorCoreOptions() {
    val state = HdrOutputOptionState()
    val old = NativeOptions(mapOf("hdr-compute-peak" to "no"))
    old.applyMode(state, HdrScreenMode.LINEAR)
    state.reset()
    val next = NativeOptions(mapOf("hdr-compute-peak" to "auto"))
    next.applyMode(state, HdrScreenMode.OFF)
    assertTrue(next.writes.isEmpty())
    assertEquals("auto", next.values["hdr-compute-peak"])
  }
}
