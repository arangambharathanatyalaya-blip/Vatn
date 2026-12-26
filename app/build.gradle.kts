
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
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

// Automatically install Nemo launcher icons from the project root.
tasks.register("installNemoLauncherIcons") {
    doLast {
        val projectRoot = rootProject.projectDir
        val resources = projectDir.resolve("src/main/res")

        val iconFiles = mapOf(
            "ic_launcher.png" to "mipmap-nodpi",
            "ic_launcher_round.png" to "mipmap-nodpi",
            "ic_launcher.xml" to "mipmap-anydpi-v26",
            "ic_launcher_round.xml" to "mipmap-anydpi-v26",
            "nemo_launcher_foreground.png" to "drawable-nodpi",
            "ic_launcher_background.xml" to "values"
        )

        iconFiles.forEach { (fileName, folder) ->
            val source = projectRoot.resolve(fileName)

            if (!source.exists()) {
                throw GradleException(
                    "Nemo icon file missing from project root: $fileName"
                )
            }

            copy {
                from(source)
                into(resources.resolve(folder))
            }
        }

        println("Nemo launcher icons installed successfully!")
    }
}

tasks.named("preBuild") {
    dependsOn("installNemoLauncherIcons")
}
