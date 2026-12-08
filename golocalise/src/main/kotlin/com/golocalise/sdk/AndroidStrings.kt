package com.golocalise.sdk

// MARK: Lookup in Android strings.xml form

/**
 * The text of [key] exactly as `Resources.getString()` returns it for this project's Android
 * `strings.xml` export, from the current OTA release, or `null` when the release does not have it.
 *
 * It is meant to sit in front of an app's own string resources (for example in a `Resources`
 * wrapper), so code that formats with `getString(id, args)` or `String.format()` keeps working:
 *
 * - Placeholders come back in Android form, as the export writes them: `{0}` is `%s` when it is
 *   the only argument and `%1$s` otherwise, `{0:number}` is `%1$d`, `{0:decimal:2}` is `%1$.2f`,
 *   and a literal `%` next to placeholders is `%%`. Plural forms are always numbered.
 * - XML entities brought over from old Android files (`&amp;`) are decoded, as the export does.
 * - [key] may be the GoLocalise key or its Android resource name (`status.0` is `status_0`).
 * - [namespaces] are searched in order; the first that has the key wins.
 * - A plural key returns its `other` form; use [androidQuantityString] for the others.
 *
 * Never touches the network; safe to call from any thread.
 */
public fun GoLocaliseClient.androidString(key: String, namespaces: List<String>): String? =
  cachedForRelease("s" + SEPARATOR + namespaces.joinToString(SEPARATOR) + RECORD + key) { artifact ->
    resolveAndroidString(key, namespaces, artifact, quantity = null)
  }

/**
 * [androidString], kept only when it is safe to format with the arguments the app passes for
 * [formatOf], the text the app was built with (usually its own default `strings.xml` value).
 *
 * Returns `null`, so the app uses its bundled text, when the release's text reads an argument
 * [formatOf] does not, reads one as another kind (`%d` where the app passes `%s`), or is not a
 * valid format. A release can then never make `String.format()` throw or print garbage. Reading
 * fewer arguments than [formatOf] is allowed. With no [formatOf], only text that reads no
 * arguments is returned.
 */
public fun GoLocaliseClient.androidString(
  key: String,
  namespaces: List<String>,
  formatOf: String?,
): String? {
  val value = androidString(key, namespaces) ?: return null
  return if (androidFormatFits(value, formatOf)) value else null
}

/**
 * The [quantity] form (`zero`, `one`, `two`, `few`, `many`, `other`) of the plural [key] as
 * `Resources.getQuantityString()` reads it from this project's Android export, or `null` when the
 * release has no such plural. A form the plural lacks falls back to `other`, as Android does.
 * Same placeholder rules as [androidString]; the count is argument 1.
 */
public fun GoLocaliseClient.androidQuantityString(
  key: String,
  namespaces: List<String>,
  quantity: String,
): String? =
  cachedForRelease("q" + SEPARATOR + quantity + SEPARATOR + namespaces.joinToString(SEPARATOR) + RECORD + key) { artifact ->
    resolveAndroidString(key, namespaces, artifact, quantity)
  }

/** [androidQuantityString], kept only when it fits [formatOf] (see [androidString]). */
public fun GoLocaliseClient.androidQuantityString(
  key: String,
  namespaces: List<String>,
  quantity: String,
  formatOf: String?,
): String? {
  val value = androidQuantityString(key, namespaces, quantity) ?: return null
  return if (androidFormatFits(value, formatOf)) value else null
}

private const val SEPARATOR = "\u001F"
private const val RECORD = "\u001E"

internal fun resolveAndroidString(
  key: String,
  namespaces: List<String>,
  artifact: OtaArtifact,
  quantity: String?,
): String? {
  for (namespace in namespaces) {
    val name = resolveKey(key, namespace, artifact) ?: continue
    val plural = artifact.pluralMessages[namespace]?.get(name)
    if (plural != null) return androidPluralForm(plural, quantity ?: "other")
    if (quantity != null) continue
    val text = artifact.namespaces[namespace]?.get(name) ?: continue
    return androidStringsValue(text)
  }
  return null
}

/** The GoLocalise key in [namespace] that is [key] itself or whose Android resource name is [key]. */
private fun resolveKey(key: String, namespace: String, artifact: OtaArtifact): String? {
  val scalar = artifact.namespaces[namespace].orEmpty()
  val plurals = artifact.pluralMessages[namespace].orEmpty()
  if (key in scalar || key in plurals) return key
  return (scalar.keys.asSequence() + plurals.keys.asSequence()).firstOrNull { androidResourceName(it) == key }
}

/** The export's resource name: letters, digits and underscores only, never starting with a digit. */
internal fun androidResourceName(key: String): String {
  val name = key.replace(Regex("[^A-Za-z0-9_]"), "_")
  return if (name.firstOrNull()?.isDigit() == true) "_$name" else name
}

private fun androidPluralForm(plural: OtaPluralMessage, quantity: String): String? {
  val text = plural.forms[quantity] ?: plural.forms["other"] ?: return null
  val shows = plural.forms.values.any { it.contains("{${plural.variable}}") }
  val reference = plural.forms["other"] ?: text
  val order = placeholderOrder(decodeXmlEntities(reference), if (shows) plural.variable else null)
  return convertAndroidPlaceholders(decodeXmlEntities(text), order, numbered = true)
}

/** A translation's text as the Android export writes it, after Android reads the escapes. */
internal fun androidStringsValue(text: String): String {
  val decoded = decodeXmlEntities(text)
  return convertAndroidPlaceholders(decoded, placeholderOrder(decoded, null), numbered = false)
}

// Text brought over from Android files can hold XML entities as written; the export decodes them.
private val xmlEntity = Regex("&(amp|lt|gt|quot|apos);")
private val xmlEntities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'")

private fun decodeXmlEntities(text: String): String =
  xmlEntity.replace(text) { xmlEntities.getValue(it.groupValues[1]) }

// MARK: Placeholders (same rules as the GoLocalise Android export, "Arguments: auto")

private sealed interface PlaceholderSpec {
  data object Text : PlaceholderSpec
  data object Number : PlaceholderSpec
  data class Decimal(val digits: Int) : PlaceholderSpec
}

private class PlaceholderOrder(val order: List<String>, val types: Map<String, PlaceholderSpec>)

private data class Argument(val position: Int, val spec: PlaceholderSpec)

// `${name}` is a template variable the app fills itself, kept as written.
private val tokenPattern = Regex("""\{\{|\}\}|(?<!\$)\{([^{}]+)\}""")
private val indexedPattern = Regex("""^(\d+)(?::(number|decimal:(\d)))?$""")
private val namedPattern = Regex("""^([A-Za-z_][A-Za-z0-9_]*)(?::(number|decimal:(\d)))?$""")
// A literal % that is not already a format specifier ("% off" is text), or an existing `%%` pair
// (text brought over already escaped), which stays one literal %.
private val literalPercentPattern =
  Regex("""%%|%(?!(?:\d+\$)?[-+0]*\d*(?:\.\d+)?(?:hh|h|ll|l|q|z|t|j)?[@diuxXfFeEgGsScC])""")

private fun parseToken(name: String): Pair<String, PlaceholderSpec>? {
  val match = indexedPattern.matchEntire(name) ?: namedPattern.matchEntire(name) ?: return null
  val spec = when {
    match.groupValues[2] == "number" -> PlaceholderSpec.Number
    match.groupValues[3].isNotEmpty() -> PlaceholderSpec.Decimal(match.groupValues[3].toInt())
    else -> PlaceholderSpec.Text
  }
  return match.groupValues[1] to spec
}

/**
 * Placeholder ids in argument order: the plural variable first, then `{0}`, `{1}`… by number
 * (gaps kept; text counted from `{1}` starts at argument 1), then named ones in order of appearance.
 */
private fun placeholderOrder(text: String, pluralVariable: String?): PlaceholderOrder {
  val seen = mutableListOf<String>()
  val types = mutableMapOf<String, PlaceholderSpec>()
  if (pluralVariable != null) {
    seen += pluralVariable
    types[pluralVariable] = PlaceholderSpec.Number
  }
  for (match in tokenPattern.findAll(text)) {
    val name = match.groups[1]?.value ?: continue
    val (id, spec) = parseToken(name) ?: continue
    if (id !in seen) seen += id
    if (types[id] == null || types[id] == PlaceholderSpec.Text) types[id] = spec
  }
  val head = listOfNotNull(pluralVariable)
  val rest = seen.filter { it != pluralVariable }
  val indexed = rest.mapNotNull { it.toIntOrNull()?.let { number -> it to number } }.sortedBy { it.second }
  val named = rest.filter { it.toIntOrNull() == null }
  val first = if (head.isEmpty() && indexed.firstOrNull()?.second == 1) 1 else 0
  val slots = head.toMutableList()
  val highest = indexed.lastOrNull()?.second ?: -1
  for (index in first..highest) {
    slots += indexed.firstOrNull { it.second == index }?.first ?: "\u0000gap$index"
  }
  return PlaceholderOrder(slots + named, types)
}

private fun convertAndroidPlaceholders(text: String, reference: PlaceholderOrder, numbered: Boolean): String {
  val order = reference.order.toMutableList()
  val parts = mutableListOf<Any>() // String or Argument
  val used = mutableListOf<Int>()
  var last = 0
  for (match in tokenPattern.findAll(text)) {
    parts += text.substring(last, match.range.first)
    last = match.range.last + 1
    when (match.value) {
      "{{" -> { parts += "{"; continue }
      "}}" -> { parts += "}"; continue }
    }
    val (id, own) = parseToken(match.groupValues[1]) ?: return text // Not a placeholder: as written.
    if (id !in order) order += id
    val spec = if (own != PlaceholderSpec.Text) own else reference.types[id] ?: PlaceholderSpec.Text
    val position = order.indexOf(id) + 1
    used += position
    parts += Argument(position, spec)
  }
  parts += text.substring(last)
  if (used.isEmpty()) return text
  val simple = !numbered && used.size == 1 && used[0] == 1
  return parts.joinToString("") { part ->
    if (part !is Argument) return@joinToString literalPercentPattern.replace(part as String, "%%")
    val (position, spec) = part
    val letter = when (spec) {
      PlaceholderSpec.Text -> "s"
      PlaceholderSpec.Number -> "d"
      is PlaceholderSpec.Decimal -> ".${spec.digits}f"
    }
    if (simple) "%$letter" else "%$position\$$letter"
  }
}

// MARK: Format safety

private enum class FormatArgument { TEXT, INTEGER, DECIMAL, CHARACTER, BOOLEAN, HASH }

/**
 * The arguments a `java.util.Formatter` pattern reads, by position (1-based) and kind, or `null`
 * when it is not a valid pattern, mixes numbered and plain specifiers, or uses one this check
 * does not allow (`%<s`, dates, `*`).
 */
internal fun androidFormatArguments(text: String): Map<Int, String>? {
  var index = 0
  val arguments = mutableMapOf<Int, FormatArgument>()
  var sequential = 0
  var numbered = false
  var plain = false
  fun digit(at: Int) = at < text.length && text[at].isDigit()
  while (index < text.length) {
    if (text[index] != '%') { index++; continue }
    index++
    if (index >= text.length) return null
    if (text[index] == '%' || text[index] == 'n') { index++; continue }
    var position: Int? = null
    val digitsStart = index
    while (digit(index)) index++
    if (index > digitsStart && index < text.length && text[index] == '$') {
      position = text.substring(digitsStart, index).toIntOrNull()?.takeIf { it > 0 } ?: return null
      index++
    } else {
      index = digitsStart
    }
    while (index < text.length && text[index] in "-#+ 0,(") index++
    if (index < text.length && text[index] == '<') return null
    while (digit(index)) index++
    if (index < text.length && text[index] == '.') {
      index++
      while (digit(index)) index++
    }
    if (index >= text.length) return null
    val kind = when (text[index]) {
      's', 'S' -> FormatArgument.TEXT
      'd', 'o', 'x', 'X' -> FormatArgument.INTEGER
      'f', 'e', 'E', 'g', 'G', 'a', 'A' -> FormatArgument.DECIMAL
      'c', 'C' -> FormatArgument.CHARACTER
      'b', 'B' -> FormatArgument.BOOLEAN
      'h', 'H' -> FormatArgument.HASH
      else -> return null // dates (%t), or not a conversion at all
    }
    index++
    val slot = if (position != null) {
      numbered = true
      position
    } else {
      plain = true
      ++sequential
    }
    if (numbered && plain) return null
    val existing = arguments[slot]
    if (existing != null && existing != kind) return null
    arguments[slot] = kind
  }
  return arguments.mapValues { it.value.name }
}

/**
 * Whether [text] can replace [reference] under `String.format()` with the arguments the app
 * passes for [reference]: every argument [text] reads must be one [reference] reads, of the same
 * kind. Reading fewer is allowed. With no usable reference, only text that reads no arguments fits.
 */
internal fun androidFormatFits(text: String, reference: String?): Boolean {
  val used = androidFormatArguments(text) ?: return false
  if (used.isEmpty()) return true
  val expected = reference?.let(::androidFormatArguments) ?: return false
  return used.all { (slot, kind) -> expected[slot] == kind }
}
