plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.clicknoor.app"
    compileSdk = 35
    defaultConfig { applicationId = "com.clicknoor.app"; minSdk = 24; targetSdk = 35; versionCode = 1; versionName = "1.0" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        getByName("release") {
            // Keep the existing debug certificate so this APK can update the installed debug build.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}
dependencies {
    implementation("org.opencv:opencv:4.10.0")
}
