package com.golocalise.sdk

import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

public class AndroidStringsTest {
  private val projectId = "project-1"
  private val environment = "production"

  // Expected values are what the GoLocalise server's Android export writes for the same text
  // (platform-export.ts convertEntry, "Arguments: auto"), as Resources.getString() reads it back.
  private val serverAndroidExport = listOf(
    "Hello {0}" to "Hello %s",
    "Please deliver {0}'s order first.\n {0} is closer." to "Please deliver %1\$s's order first.\n %1\$s is closer.",
    "{0} of {1}" to "%1\$s of %2\$s",
    "{1} then {0}" to "%2\$s then %1\$s",
    "{0:number} items" to "%d items",
    "Allowed {0:number} % threshold." to "Allowed %d %% threshold.",
    "50% off" to "50% off",
    "Fast &amp; easy {0}" to "Fast & easy %s",
    "{{literal}} {0}" to "{literal} %s",
    "{name} and {0}" to "%2\$s and %1\$s",
    "{1} and {2}" to "%1\$s and %2\$s",
    "{0:decimal:2} USD" to "%.2f USD",
    "\${applicationName} {0}" to "\${applicationName} %s",
    "No placeholders here" to "No placeholders here",
    "{0} saved 10%" to "%s saved 10%%",
    "&lt;b&gt;{0}&lt;/b&gt; is ready" to "<b>%s</b> is ready",
  )

  @Test
  public fun textMatchesTheServerAndroidExport() {
    for ((text, expected) in serverAndroidExport) {
      assertEquals(text, expected, androidStringsValue(text))
    }
  }

  @Test
  public fun pluralFormsMatchTheServerAndroidExport(): Unit = runTest {
    val client = clientWith(
      artifact(
        plurals = mapOf(
          "items" to OtaPluralMessage(
            variable = "count",
            forms = mapOf("one" to "One item for {0}", "few" to "{count} items for {0}", "other" to "{count} items for {0}"),
          ),
          "minutes" to OtaPluralMessage(variable = "count", forms = mapOf("one" to "دقيقة واحدة", "other" to "{0} دقيقة")),
        ),
      ),
    )
    val namespaces = listOf("default")
    assertEquals("One item for %2\$s", client.androidQuantityString("items", namespaces, "one"))
    assertEquals("%1\$d items for %2\$s", client.androidQuantityString("items", namespaces, "few"))
    assertEquals("%1\$d items for %2\$s", client.androidQuantityString("items", namespaces, "other"))
    // A form the plural lacks falls back to "other", as Android does.
    assertEquals("%1\$d items for %2\$s", client.androidQuantityString("items", namespaces, "many"))
    assertEquals("دقيقة واحدة", client.androidQuantityString("minutes", namespaces, "one"))
    assertEquals("%1\$s دقيقة", client.androidQuantityString("minutes", namespaces, "other"))
    // A plural read as a plain string is its "other" form.
    assertEquals("%1\$d items for %2\$s", client.androidString("items", namespaces))
    // A plain string is not a plural.
    assertNull(client.androidQuantityString("plain", namespaces, "one"))
  }

  @Test
  public fun looksUpNamespacesInOrderAndByAndroidResourceName(): Unit = runTest {
    val client = clientWith(
      artifact(
        namespaces = mapOf(
          "default" to mapOf("title" to "Default title", "status.0" to "Pending", "2fa_code" to "Code"),
          "Common" to mapOf("title" to "Common title", "only_common" to "Common only"),
        ),
      ),
    )
    assertEquals("Common title", client.androidString("title", listOf("Common", "default")))
    assertEquals("Default title", client.androidString("title", listOf("default", "Common")))
    assertEquals("Common only", client.androidString("only_common", listOf("default", "Common")))
    assertEquals("Pending", client.androidString("status_0", listOf("default")))
    assertEquals("Pending", client.androidString("status.0", listOf("default")))
    assertEquals("Code", client.androidString("_2fa_code", listOf("default")))
    assertNull(client.androidString("missing", listOf("default", "Common")))
    assertNull(client.androidString("title", listOf("Chat-Keys")))
  }

  @Test
  public fun noReleaseMeansNoText() {
    val client = GoLocaliseClient(configuration(Transport(emptyList())))
    assertNull(client.androidString("title", listOf("default")))
    assertNull(client.androidString("title", listOf("default"), formatOf = "Title"))
    assertNull(client.androidQuantityString("items", listOf("default"), "one"))
  }

  @Test
  public fun textThatDoesNotFitTheAppsArgumentsIsRefused(): Unit = runTest {
    val client = clientWith(
      artifact(
        namespaces = mapOf(
          "default" to mapOf(
            "greeting" to "Hi {0}",
            "two" to "{0} and {1}",
            "count" to "{0:number} items",
            "plain" to "Welcome",
            "fewer" to "Your order is ready",
          ),
        ),
      ),
    )
    val ns = listOf("default")
    assertEquals("Hi %s", client.androidString("greeting", ns, formatOf = "Hello %s"))
    assertEquals("Hi %s", client.androidString("greeting", ns, formatOf = "Hello %1\$s"))
    // Reads argument 2, which the app does not pass for "Hello %s".
    assertNull(client.androidString("two", ns, formatOf = "Hello %s"))
    assertEquals("%1\$s and %2\$s", client.androidString("two", ns, formatOf = "%1\$s, %2\$s"))
    // %d where the app passes a string.
    assertNull(client.androidString("count", ns, formatOf = "%s items"))
    assertEquals("%d items", client.androidString("count", ns, formatOf = "%d things"))
    // Text without arguments always fits; reading fewer arguments is allowed.
    assertEquals("Welcome", client.androidString("plain", ns, formatOf = null))
    assertEquals("Your order is ready", client.androidString("fewer", ns, formatOf = "Order %s is ready"))
    // With no reference, text that reads arguments is refused.
    assertNull(client.androidString("greeting", ns, formatOf = null))
  }

  @Test
  public fun formatSafetyCheck() {
    assertTrue(androidFormatFits("Hi", null))
    assertTrue(androidFormatFits("100%% sure", null))
    assertTrue(androidFormatFits("Line%nbreak", null))
    assertTrue(androidFormatFits("%2\$s by %1\$s", "%1\$s by %2\$s"))
    assertTrue(androidFormatFits("%.2f USD", "%1\$.1f dollars"))
    assertFalse(androidFormatFits("%s and %1\$s", "%1\$s and %2\$s")) // mixes plain and numbered
    assertFalse(androidFormatFits("%<s again", "%s again")) // relative index
    assertFalse(androidFormatFits("%tY", "%tY")) // dates are refused
    assertFalse(androidFormatFits("50%", "50%")) // not a valid pattern
    assertFalse(androidFormatFits("%s", "%d"))
    assertFalse(androidFormatFits("%3\$s", "%1\$s %2\$s"))
    assertTrue(androidFormatFits("%s", "Hello %s"))
  }

  @Test
  public fun aNewReleaseReplacesRememberedText(): Unit = runTest {
    val first = artifact(namespaces = mapOf("default" to mapOf("title" to "Old")), release = 1)
    val second = artifact(namespaces = mapOf("default" to mapOf("title" to "New {0}")), release = 2)
    val transport = Transport(responses(first) + responses(second))
    val client = GoLocaliseClient(configuration(transport))
    assertEquals(RefreshResult.Updated(1), client.initialize())
    assertEquals("Old", client.androidString("title", listOf("default")))
    assertEquals(RefreshResult.Updated(2), client.refresh())
    assertEquals("New %s", client.androidString("title", listOf("default")))
  }

  // MARK: Helpers

  private class Transport(responses: List<OtaHttpResponse>) : OtaTransport {
    private val queue = ArrayDeque(responses)
    override suspend fun get(url: URL, headers: Map<String, String>, timeoutMillis: Int): OtaHttpResponse =
      queue.removeFirstOrNull() ?: throw java.io.IOException("offline")
  }

  private suspend fun clientWith(artifact: OtaArtifact): GoLocaliseClient {
    val client = GoLocaliseClient(configuration(Transport(responses(artifact))))
    assertEquals(RefreshResult.Updated(artifact.release), client.initialize())
    return client
  }

  private fun configuration(transport: OtaTransport): GoLocaliseConfiguration = GoLocaliseConfiguration(
    URL("https://api.example.com"), "gl_sdk_public_test_token", projectId, environment, "en",
    transport = transport,
  )

  private fun artifact(
    namespaces: Map<String, Map<String, String>> = emptyMap(),
    plurals: Map<String, OtaPluralMessage> = emptyMap(),
    release: Int = 1,
  ): OtaArtifact {
    val scalar = namespaces.toMutableMap()
    if (plurals.isNotEmpty()) {
      scalar["default"] = scalar["default"].orEmpty() + mapOf("plain" to "Plain") +
        plurals.mapValues { it.value.forms.getValue("other") }
    }
    return OtaArtifact(
      1, projectId, environment, release, "en", scalar,
      if (plurals.isEmpty()) emptyMap() else mapOf("default" to plurals),
    )
  }

  private fun responses(artifact: OtaArtifact): List<OtaHttpResponse> {
    val body = Json.encodeToString(artifact).encodeToByteArray()
    val hash = "sha256:" + MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
    val manifest = OtaManifest(
      1, projectId, environment, artifact.release, "2026-01-01T00:00:00Z",
      mapOf("en" to ManifestLocale(hash, "/artifacts/${artifact.release}/en.json", body.size)),
    )
    return listOf(
      OtaHttpResponse(200, body = Json.encodeToString(manifest).encodeToByteArray()),
      OtaHttpResponse(200, body = body),
    )
  }
}
