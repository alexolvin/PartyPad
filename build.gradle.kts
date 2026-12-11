// Root build file. Plugin versions come from gradle/libs.versions.toml.
// AGP 9.x provides built-in Kotlin support; only the Compose-compiler plugin is
// applied separately (pinned to the Kotlin version AGP bundles).
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}
