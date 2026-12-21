// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin), so the Kotlin Android plugin is not applied
    id("com.android.application") version "9.5.3" apply false
    id("com.android.library") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
}
