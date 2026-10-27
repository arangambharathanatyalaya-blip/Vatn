plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nemo.ai"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.nemo.ai"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "1.6"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Draws the AI's SVG diagrams inside the PDF / picture exports.
    implementation("com.caverock:androidsvg-aar:1.4")
}
