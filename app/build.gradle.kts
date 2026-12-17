plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.clicknoor.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.clicknoor.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0-full"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Produce a complete, unshrunk installable APK for testing.
    // The release variant is signed with the standard debug key so it can
    // be installed directly; this is not a Play Store production signature.
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("org.opencv:opencv:4.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
