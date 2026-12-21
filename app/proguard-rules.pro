# SPDX-License-Identifier: GPL-3.0-or-later
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.**
# serialised room checks
-keepclassmembers @kotlinx.serialization.Serializable class dev.shanxal.proxima.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
# Shizuku starts the shell service by class name in another process
-keep class dev.shanxal.proxima.shizuku.ShellService { <init>(); *; }
-keep class dev.shanxal.proxima.shizuku.IShellService** { *; }
