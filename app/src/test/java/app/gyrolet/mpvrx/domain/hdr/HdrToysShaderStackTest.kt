// SPDX-License-Identifier: AGPL-3.0-or-later
package app.gyrolet.mpvrx.domain.hdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrToysShaderStackTest {
  private class Runtime(private val shaderList: String?) : MpvShaderRuntime {
    val commands = mutableListOf<List<String>>()
    val propertyWrites = mutableListOf<Pair<String, String>>()
    override fun command(vararg args: String) {
      commands += args.toList()
    }
    override fun getPropertyString(property: String): String? = shaderList
    override fun setPropertyString(property: String, value: String) {
      propertyWrites += property to value
    }
  }

  @Test
  fun normalPlaybackNeverRewritesOrClearsAnUnrelatedShaderList() {
    for (list in listOf(null, "", "anime4k.glsl:/custom/hdr-toys-experiment.glsl:ambient.glsl")) {
      val runtime = Runtime(list)
      clearActiveHdrToysShaders(runtime, "/data/files/shaders")
      assertTrue(runtime.commands.isEmpty())
      assertTrue(runtime.propertyWrites.isEmpty())
    }
  }

  @Test
  fun onlyActualBundledHdrPathsAreRemovedAndOtherShadersStayInPlace() {
    val relative = "~~/shaders/hdr-toys/utils/clip_both.glsl"
    val absolute = "/data/files/shaders/hdr-toys/old_shader.glsl"
    val runtime = Runtime("anime4k.glsl:$relative:$absolute:ambient.glsl")
    clearActiveHdrToysShaders(runtime, "/data/files/shaders")
    assertEquals(
      listOf(
        listOf("change-list", "glsl-shaders", "remove", absolute),
        listOf("change-list", "glsl-shaders", "remove", relative),
      ),
      runtime.commands,
    )
    assertTrue(runtime.propertyWrites.isEmpty())
  }
}
