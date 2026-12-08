# GoLocalise Android SDK

The Android/Kotlin library implements GoLocalise OTA protocol v1 for Android API
26+. The public artifact is available from Maven Central. Ensure
`mavenCentral()` is in your dependency repositories, then add:

```kotlin
implementation("me.golocalise:golocalise-android:1.3.0")
```

Create one long-lived client:

```kotlin
val client = GoLocaliseClient(
  GoLocaliseConfiguration(
    baseUrl = URL("https://api.golocalise.me"),
    token = "gl_sdk_your_public_read_token",
    projectId = "your-project-id",
    environment = "production",
    locale = "ar",
    cache = FileCacheAdapter(File(context.cacheDir, "golocalise")),
    bundled = AndroidResourcesBundledTranslations(
      context.resources,
      mapOf("common.welcome" to R.string.common_welcome),
    ),
  ),
)

lifecycleScope.launch { client.initialize() }

// Always synchronous: OTA memory → Android string resource → fallback → key.
val title = client.translation("welcome", namespace = "common", fallback = "Welcome")
```

For resource fallback, provide an explicit key-to-resource-ID map as shown. This
keeps resource references type-safe and visible to Android's resource shrinker.
`initialize()`, `refresh()`, and `setLocale()` are suspend functions. Lookup never
performs network or disk I/O.

The client verifies scope, protocol, origin, byte size, and SHA-256 before an
atomic cache replacement. Failures preserve last-known-good OTA content and
bundled resources. When the project turns OTA off in GoLocalise, the server
answers HTTP 410 with code `ota_disabled`; `refresh()` then returns
`RefreshResult.Disabled`, removes the saved release for that locale, and lookups
use the bundled text until OTA is turned on and a later refresh downloads a
release. Custom `PersistentCacheAdapter`s can override `remove(key)`; the default
saves an empty value instead. The runnable `:sample` module is a configuration-driven Compose
demo with release status, supported-locale switching, search, namespace filtering,
explicit refresh, `LazyColumn` rendering, and RTL support.

## Apps that read `strings.xml` (`R.string`) (1.3.0)

For an app whose text lives in `strings.xml` exported from GoLocalise, `androidString()`
returns a key's release text exactly as `Resources.getString()` would return it from the
export: `%s` / `%1$s` / `%d` placeholders, `&amp;` decoded, and the Android resource name
(`status_0`) accepted as the key. Put it in front of the app's own resources (a `Resources`
wrapper), passing the bundled text as `formatOf`:

```kotlin
val bundledText = resources.getString(id)
val text = client.androidString(
  key = resources.getResourceEntryName(id),
  namespaces = listOf("default", "Common"),
  formatOf = bundledText,
) ?: bundledText
```

With `formatOf`, release text that reads an argument the app does not pass, or reads it
as another kind (`%d` where the app passes `%s`), returns `null`, so `String.format()`
never throws. Plurals: `androidQuantityString(key, namespaces, quantity = "few", formatOf)`.
`pluralTranslations(namespace)` lists the release's plural keys with their raw forms.

## Text that does not fit the arguments (1.2.0)

`translation(key, arguments)` and plural forms skip release text whose
placeholders do not fit the arguments of the bundled text, and use the bundled
text (then the fallback) instead of showing a raw `%2$s` or `{1}`. In `{0}`
text, an existing `%%` (already escaped) shows as one `%`.

## Build-only namespaces

Namespaces set to **Build only** in GoLocalise are left out of OTA releases.
Download them in your CI/CD pipeline, one `<namespace>.json` per namespace, from
`GET /api/v1/projects/{projectId}/translations?environment=production&namespace=<name>&format=json`
(ready-made Bitbucket Pipelines and GitHub Actions steps are in the Developer
Hub), and bundle them with the app. Lookups fall back to these bundled strings.

Write the files to `src/main/assets/golocalise`, then:

```kotlin
val bundled = ExportedBundledTranslations.fromAssets(context.assets, "golocalise")
```

## Public API

Every app pins a version, so a release must never break one that upgrades. The public API
is recorded in `golocalise/api/golocalise.api`, and `apiCheck` fails when it changes.
Adding API is a minor release: run `./gradlew :golocalise:apiDump` and commit the file.
Changing or removing anything in it is a major release.
