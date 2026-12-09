plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.contour.eq.wear"
    compileSdk = 35

    defaultConfig {
        // Must match the phone app (and its signing key) for the Wear Data Layer to connect them.
        applicationId = "com.contour.eq"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("contour") {
            storeFile = rootProject.file("keystore/contour.jks")
            storePassword = "contoureq"
            keyAlias = "contour"
            keyPassword = "contoureq"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("contour") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("contour")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.wear.tiles:tiles:1.4.1")
    implementation("androidx.wear.protolayout:protolayout:1.2.1")
    implementation("com.google.guava:guava:33.3.1-android")
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
}
