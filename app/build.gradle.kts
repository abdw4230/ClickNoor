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

    // Keep debug convenient for testing; optimize the user-facing release APK.
    // The release variant uses the debug key for direct testing, not Play Store publication.
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
}
