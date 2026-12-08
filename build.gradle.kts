plugins {
  id("com.android.library") version "8.13.2" apply false
  id("com.android.application") version "8.13.2" apply false
  id("org.jetbrains.kotlin.android") version "2.2.20" apply false
  id("org.jetbrains.kotlin.plugin.compose") version "2.2.20" apply false
  id("org.jetbrains.kotlin.plugin.serialization") version "2.2.20" apply false
  // Records the public API in golocalise/api/*.api; apiCheck fails when it changes unannounced.
  id("org.jetbrains.kotlinx.binary-compatibility-validator") version "0.17.0"
}

apiValidation {
  ignoredProjects += "sample"
}
