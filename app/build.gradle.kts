plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val clickNoorBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
val clickNoorVersionName = System.getenv("CLICKNOOR_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0-full"

android {
    namespace = "com.clicknoor.app"
    compileSdk = 35

    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "com.clicknoor.app"
        minSdk = 24
        targetSdk = 35
        versionCode = clickNoorBuildNumber
        versionName = clickNoorVersionName
        val adminBuildId = System.getenv("CLICKNOOR_ADMIN_BUILD_ID") ?: "000000"
        buildConfigField("String", "ADMIN_BUILD_ID", "\"$adminBuildId\"")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Preserve the complete installable APK payload used by the 61 MB full build.
    // Keep release unshrunk so the full bundled runtime/native payload is retained.
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    // Retain OpenCV native runtime bundled in the full-size ClickNoor APK.
    implementation("org.opencv:opencv:4.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
