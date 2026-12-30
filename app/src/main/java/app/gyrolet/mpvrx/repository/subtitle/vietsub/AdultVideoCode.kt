package app.gyrolet.mpvrx.repository.subtitle.vietsub

/** Finds the product code (SSIS-123, FC2-PPV-1234567, ...) inside an adult video's file name. */
object AdultVideoCode {
  private val fc2 = Regex("""(?i)fc2[-_ ]*(?:ppv)?[-_ ]*(\d{5,8})""")
  private val heyzo = Regex("""(?i)heyzo[-_ ]*(?:hd[-_ ]*)?(\d{4})""")
  private val dated = Regex("""(?<!\d)(\d{6})[-_](\d{3})(?!\d)""")
  private val dashed = Regex("""(?<![A-Za-z])([A-Za-z]{2,6})[-_](\d{2,5})(?![A-Za-z0-9]|\.\d)""")
  private val padded = Regex("""(?<![A-Za-z])([A-Za-z]{2,6})00(\d{3})(?!\d)""")
  private val joined = Regex("""(?<![A-Za-z0-9])([A-Za-z]{3,5})(\d{3})(?![A-Za-z0-9])""")
  private val sitePrefix = Regex("""(?i)[a-z0-9-]+\.(?:com|net|org|tv|cc|me|xyz)[@_ -]*""")

  private val notLabels =
    setOf(
      "web", "hdr", "uhd", "fhd", "hd", "sd", "bd", "dl", "rip", "hevc", "avc", "aac", "ac", "eac", "ddp", "dts",
      "mp", "vp", "ep", "vol", "part", "cd", "top", "season", "episode", "chapter", "img", "vid", "dsc", "pxl",
      "screen", "track", "clip", "video", "movie", "sub", "no", "ch", "bit", "fps", "kbps",
    )

  fun find(name: String): String? {
    val text = sitePrefix.replace(name, " ")
    fc2.find(text)?.let { return "FC2-PPV-${it.groupValues[1]}" }
    heyzo.find(text)?.let { return "HEYZO-${it.groupValues[1]}" }
    for (pattern in listOf(dashed, padded, joined)) {
      pattern.findAll(text)
        .firstOrNull { it.groupValues[1].lowercase() !in notLabels }
        ?.let { return "${it.groupValues[1].uppercase()}-${it.groupValues[2]}" }
    }
    return dated.find(text)?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }
  }

  /** True when [title] names the same video as [code], however the separator or zero padding is written. */
  fun matches(
    code: String,
    title: String,
  ): Boolean {
    val label = code.substringBefore('-')
    val number = code.substringAfterLast('-')
    val pattern =
      when {
        code.startsWith("FC2-") -> """(?<![a-z0-9])fc2[-_ ]*(?:ppv)?[-_ ]*$number(?!\d)"""
        label.all(Char::isDigit) -> """(?<!\d)$label[-_ ]*$number(?!\d)"""
        else -> """(?<![a-z])${label.lowercase()}[-_ ]*0*${number.trimStart('0').ifEmpty { "0" }}(?!\d)"""
      }
    return Regex(pattern).containsMatchIn(title.lowercase())
  }
}
