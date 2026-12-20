plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.mkm.frame"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.mkm.frame"
        minSdk = 29
        targetSdk = 35
        versionCode = 16
        versionName = "0.6.1"
    }
    // The signing key stays on the build machine only (never committed). Updates must be signed
    // with the same key, or Android refuses to install them over the existing app.
    val key = file("mkm-frame.jks")
    signingConfigs {
        if (key.exists()) create("mkm") {
            storeFile = key; storePassword = System.getenv("MKM_KEY_PASS") ?: "mkmframe"; keyAlias = "mkm"; keyPassword = System.getenv("MKM_KEY_PASS") ?: "mkmframe"
        }
    }
    buildTypes {
        release { isMinifyEnabled = false; signingConfigs.findByName("mkm")?.let { signingConfig = it } }
        debug { signingConfigs.findByName("mkm")?.let { signingConfig = it } }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    implementation(project(":engine"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.webkit:webkit:1.12.1")
}
