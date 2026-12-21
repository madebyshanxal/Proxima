// SPDX-License-Identifier: GPL-3.0-or-later
//
// :monitor talks to the USB Wi-Fi adapter through the separate capture-helper program
// (../capture-helper, GPL-2.0-only). The helper is built here with the NDK's CMake and
// packaged as lib/arm64-v8a/libproxima_capture.so. It is executed as its own process
// and never loaded into the app (System.loadLibrary is never called on it).

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.gradle.process.ExecOperations
import javax.inject.Inject
import java.util.Properties

plugins {
    id("com.android.library")
}

val ndkVersionUsed = "28.2.13676358"
val cmakeVersionUsed = "4.1.2"

android {
    namespace = "dev.shanxal.proxima.monitor"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = ndkVersionUsed
    defaultConfig {
        minSdk = 33
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.core:core-ktx:1.20.0")
    testImplementation("junit:junit:4.13.2")
}

/** Configures and builds ../capture-helper for arm64-v8a, then copies the executable out. */
abstract class BuildCaptureHelper @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty
    @get:Input abstract val sdkDir: Property<String>
    @get:Input abstract val ndkVersion: Property<String>
    @get:Input abstract val cmakeVersion: Property<String>
    @get:Internal abstract val workDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val sdk = File(sdkDir.get())
        val ndk = sdk.resolve("ndk/${ndkVersion.get()}")
        val cmakeBin = sdk.resolve("cmake/${cmakeVersion.get()}/bin")
        val exe = if (System.getProperty("os.name").startsWith("Windows")) ".exe" else ""
        val cmake = cmakeBin.resolve("cmake$exe")
        val ninja = cmakeBin.resolve("ninja$exe")
        require(ndk.isDirectory) { "NDK ${ndkVersion.get()} is missing: install it with the SDK Manager" }
        require(cmake.isFile) { "CMake ${cmakeVersion.get()} is missing: install it with the SDK Manager" }
        val work = workDir.get().asFile.apply { mkdirs() }
        exec.exec {
            commandLine(
                cmake.absolutePath, "-S", sourceDir.get().asFile.absolutePath, "-B", work.absolutePath,
                "-G", "Ninja", "-DCMAKE_MAKE_PROGRAM=${ninja.absolutePath}",
                "-DCMAKE_TOOLCHAIN_FILE=${ndk.resolve("build/cmake/android.toolchain.cmake").absolutePath}",
                "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-33", "-DANDROID_STL=c++_static",
                "-DCMAKE_BUILD_TYPE=Release",
            )
        }
        exec.exec { commandLine(cmake.absolutePath, "--build", work.absolutePath, "--target", "proxima_capture") }
        val out = outputDir.get().asFile.resolve("arm64-v8a").apply { mkdirs() }
        work.resolve("libproxima_capture.so").copyTo(out.resolve("libproxima_capture.so"), overwrite = true)
    }
}

val sdkPath: String = run {
    val props = Properties()
    rootProject.file("local.properties").takeIf { it.isFile }?.reader()?.use { props.load(it) }
    props.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        ?: error("Set sdk.dir in local.properties or ANDROID_HOME")
}

val buildCaptureHelper = tasks.register<BuildCaptureHelper>("buildCaptureHelper") {
    sourceDir.set(rootProject.layout.projectDirectory.dir("capture-helper"))
    sdkDir.set(sdkPath)
    ndkVersion.set(ndkVersionUsed)
    cmakeVersion.set(cmakeVersionUsed)
    workDir.set(layout.buildDirectory.dir("capture-helper-cmake"))
    outputDir.set(layout.buildDirectory.dir("generated/captureHelperJniLibs"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildCaptureHelper, BuildCaptureHelper::outputDir)
    }
}
