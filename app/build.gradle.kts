plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (project.findProperty("vc") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "ru.glxyprog.podcast"
    compileSdk = 34

    defaultConfig {
        applicationId = "ru.glxyprog.podcast"
        minSdk = 28
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.$buildNumber"
    }

    // Сохраняем компактный APK после повышения минимальной версии Android.
    packaging { dex { useLegacyPackaging = true } }

    // Release APK подписывается защищённым ключом в CI.
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
}
