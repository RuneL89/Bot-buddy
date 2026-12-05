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
        versionCode = 14
        versionName = "0.7.2"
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
            isMinifyEnabled = false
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
    testImplementation(libs.junit)
    // Real org.json for unit tests: the android.jar stub throws, and JsonTextTest pins the
    // null-text behavior the app relies on (ENG-02).
    testImplementation(libs.org.json)
}
