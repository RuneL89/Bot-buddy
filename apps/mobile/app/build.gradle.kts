import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Release signing lives in keystore.properties next to the module (local only, gitignored).
val signingProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.botbuddy.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.botbuddy.mobile"
        minSdk = 34
        targetSdk = 35
        // Chat UX on the phone (docs/CHAT_UX_PLAN.md CU-06) released 1.3.0 / code 21 —
        // that build carried the owner-UAT ask-ending misfire (a `chips` ANSWER widget
        // collapsed the whole final answer behind the expander). 1.3.1 / 22 is the fix
        // round: ask-ending narrowed to `choice` ask widgets (Transcript.kt
        // ASK_WIDGET_TYPE); the pending-ask branch is unchanged.
        // 1.4.0 / 23 (docs/ANSWER_CLASSIFIER_PLAN.md CU-13) released the smart
        // final-answer classification loop: visibility-first rendering + per-run
        // model classification (1.3.1 / 22 stays pinned as the last heuristic build).
        // 1.5.0 / 24 releases the multi-bot feature: 4-tab bottom navigation
        // (Bots · Chat · Tasks · Hub, landing on Bots).
        // 1.5.1 / 25 raises the wizard/mascot read timeout to 300 s so a slow
        // reasoning model is never cut off by the phone before the host's
        // 240 s PhotoCraft mascot cap.
        // 1.5.2 / 26 filters the Routines list by the selected Bot chip
        // (2026-12-14 owner report: the chips only picked the owner for new routines).
        // 1.6.0 / 27 releases the approval-policy relaxation: Hub ▸ Approval rules screen (list/add/delete), narrow Always-allow copy, expiry line.
        // 1.7.0 / 28 releases the Android refinements: explicit model + effort slider, Full Access default, quiet notifications.
        // 1.7.1 / 29 makes effort levels model-specific, inherited from ZCode's effective catalog (fixes invalid levels like DeepSeek Medium).
        // 1.7.2 / 30 marks routines opened when the phone shows their results (detail view), so the host's 3-unopened-runs auto-pause never fires on a routine the owner actually reads (2026-12-19 owner report).
        // 1.7.3 / 31 dissolves the live run card into a slim display-only RunStrip above the input row; Stop morphs into the composer's circular button and enter inserts a newline (2026-12-19 owner de-cram order).
        // 1.7.4 / 32 fixes the stuck-chat bug (2026-12-16 + 2026-12-19 owner reports): the SSE
        // link self-heals on missed heartbeats (75 s read timeout vs the host's 25 s), a
        // finished run reloads the transcript even when run.started was missed
        // (ChatStore.runFinishedTick), and the chat reconciles pending rows against
        // GET /runs/:id on entry/reconnect — half-open links no longer leave Buddy "running
        // without end".
        versionCode = 32
        versionName = "1.7.4"
    }

    signingConfigs {
        if (signingProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R5-03 (ENG-01): R8 + resource shrinking on. Everything here is statically
            // referenced (Compose UI, org.json from the platform, OkHttp/Coil ship their
            // own consumer rules); the keep file only pins what R8 provably needs beyond
            // that — see proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (signingProps.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime)
    // CollectAsState for the app's lifecycle: the mascot animates only while the app is
    // resumed (plan §5.4 animation rules; the plan's own dependency list, R0–R3).
    implementation(libs.androidx.lifecycle.runtime.compose)
    // R2-06 (HW-8 phone side): ProcessLifecycleOwner drives the app-foreground flag the
    // notification rules read — result notifications only fire while the app is away.
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.multiplatform.markdown.renderer)
    implementation(libs.multiplatform.markdown.renderer.m3)
    implementation(libs.androidx.security.crypto)
    // R5-01: splash screen (Theme.SplashScreen + installSplashScreen).
    implementation(libs.androidx.core.splashscreen)
    // R5-03: baseline-profile installer hook (no profile file generated this sprint).
    implementation(libs.androidx.profileinstaller)
    testImplementation(libs.junit)
    // Real org.json for unit tests: the android.jar stub throws, and JsonTextTest pins the
    // null-text behavior the app relies on (ENG-02).
    testImplementation(libs.org.json)
}
