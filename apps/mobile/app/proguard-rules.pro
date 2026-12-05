# R5-03 (ENG-01): rules for the R8-minified release build.
#
# Analysis behind the (near-)empty file: every dependency is statically referenced —
# Compose UI, okhttp and coil ship their own consumer rules, and the two libraries the
# sprint brief called out as reflection risks are clean when checked in the artifacts:
#   • com.mikepenz markdown renderer 0.31.0 — Kotlin, no Class.forName anywhere in its
#     classes.jar; rendering dispatches through the components DSL we call directly.
#   • org.json — a platform library (android.jar); its classes are never in the APK,
#     so R8 cannot strip what the app reads at runtime.
#   • androidx.security.crypto / tink-android 1.8.0 — the only reflective spot is the
#     shaded protobuf-lite field access, and security-crypto's own bundled consumer
#     rule keeps those members. Tink itself registers primitives programmatically.
# If a runtime breakage ever shows up on a future dependency bump, add the minimal
# keep rule here with the evidence next to it.

# Found by the first R8 build (full list in build/outputs/mapping/release/
# missing_rules.txt): tink-android 1.8.0 methods are annotated with errorprone
# annotations (@RestrictedApi, @CanIgnoreReturnValue, @CheckReturnValue, @Immutable)
# and the errorprone annotations jar is compile-time-only — it never reaches the
# Android classpath. These annotations have no runtime effect, so the references
# are simply tolerated for the whole package.
-dontwarn com.google.errorprone.annotations.**

# Crash stack traces in the owner's diagnostics stay readable after obfuscation.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
