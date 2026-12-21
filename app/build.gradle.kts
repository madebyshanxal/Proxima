// SPDX-License-Identifier: GPL-3.0-or-later
import java.time.LocalDate
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Versioning: Alpha-V{version}.{revision}. The folder Alpha-V0 is version 0 revision 0; the next minor
// change is Alpha-V0.1 (appRevision = 1), a major one Alpha-V1 (appVersion = 1, appRevision = 0).
// Each new folder starts as a copy of the latest one.
val appVersion = 0
val appRevision = 0
val appStage = "alpha"
val appLabel = "Alpha-V$appVersion" + (if (appRevision > 0) ".$appRevision" else "")

android {
    namespace = "dev.shanxal.proxima"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.shanxal.proxima"
        minSdk = 33
        targetSdk = 37
        versionCode = appVersion * 1000 + appRevision + 1
        versionName = "$appVersion.$appRevision-$appStage"
        buildConfigField("String", "VERSION_LABEL", "\"$appLabel\"")
        buildConfigField("String", "SOURCE_URL", "\"https://github.com/madebyshanxal/Proxima\"")
        buildConfigField("String", "BUILD_DATE", "\"" + LocalDate.now().format(DateTimeFormatter.ofPattern("dd MMM yyyy")) + "\"")
        // the only native code is the capture helper, built for the Nord 6's arm64 CPU
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Gradle's output is debug-signed so it installs out of the box; release APKs are then
            // signed with the Proxima release key afterwards.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        // Material 3 Expressive APIs are opted into on purpose; lint's opt-in checker crashes on AGP 9.5
        disable += setOf("UnsafeOptInUsageError", "UnsafeOptInUsageWarning")
        // arm64-only on purpose: the capture helper is built for phones' arm64 CPUs
        disable += "ChromeOsAbiSupport"
        // Gradle 9.9.4 can't be downloaded on this network; 9.9.3 is current enough
        disable += "AndroidGradlePluginVersion"
        abortOnError = true
        checkReleaseBuilds = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // the capture helper must exist as a real file in the app's native library folder to be executed
        jniLibs.useLegacyPackaging = true
    }
    androidResources {
        localeFilters += listOf("en")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        )
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ranging"))
    implementation(project(":radio"))
    implementation(project(":monitor"))
    implementation(project(":discovery"))
    implementation(project(":optics"))
    implementation(project(":shizuku"))

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}

/**
 * Builds this version's CHANGELOG.md entry (the "## <label> — <date>" section of the version folder's
 * CHANGELOG.md) into the APK as assets/whats_new.md, for the in-app "What's new".
 */
abstract class WhatsNewTask : DefaultTask() {
    @get:InputFiles abstract val changelog: ConfigurableFileCollection
    @get:Input abstract val label: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val lines = changelog.files.firstOrNull { it.exists() }?.readLines().orEmpty()
        val start = lines.indexOfFirst { it.startsWith("## ${label.get()} ") || it.trim() == "## ${label.get()}" }
        val section = if (start < 0) emptyList() else lines.drop(start + 1).takeWhile { !it.startsWith("## ") }
        if (start < 0) logger.warn("CHANGELOG.md has no \"## ${label.get()}\" entry; What's new will be empty.")
        outputDir.get().asFile.apply { mkdirs() }.resolve("whats_new.md").writeText(section.joinToString("\n").trim() + "\n")
    }
}

val whatsNew = tasks.register<WhatsNewTask>("whatsNew") {
    changelog.from(rootProject.file("CHANGELOG.md"))
    label.set(appLabel)
    outputDir.set(layout.buildDirectory.dir("generated/whatsNew"))
}

androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(whatsNew, WhatsNewTask::outputDir) }
}
