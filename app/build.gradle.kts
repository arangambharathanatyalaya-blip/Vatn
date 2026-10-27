
plugins {
    id("com.android.application") version "8.6.1"
    id("org.jetbrains.kotlin.android") version "2.0.21"
}

android {
    namespace = "com.nemo.ai"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nemo.ai"
        minSdk = 24
        targetSdk = 35
        versionCode = 6
        versionName = "1.6"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.caverock:androidsvg-aar:1.4")
}
