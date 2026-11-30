plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.jimenezgarciaca.rawcam"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jimenezgarciaca.rawcam"
        // Solo Pixel 8 (salió con Android 14).
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1-diag"
    }

    signingConfigs {
        // Clave de depuración versionada para que los APK de CI se puedan
        // instalar unos encima de otros. No es una clave de publicación.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
}
