plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.contour.eq"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.contour.eq"
        // DynamicsProcessing (the multi-band EQ + limiter engine) needs Android 9+
        minSdk = 28
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Every CI build gets a higher version so it installs as an update
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.3." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        // Sideloaded builds update themselves from GitHub Releases; the Play build must not.
        buildConfigField("boolean", "SELF_UPDATE", "true")
        // GitHub builds are the developer/tester channel: everything unlocked. Play builds sell Pro.
        buildConfigField("boolean", "PRO_FREE", "true")
    }

    // One permanent key (committed on purpose: personal sideloaded app) so every new
    // build installs as an update instead of conflicting with the last one.
    signingConfigs {
        create("contour") {
            storeFile = rootProject.file("keystore/contour.jks")
            storePassword = "contoureq"
            keyAlias = "contour"
            keyPassword = "contoureq"
        }
        // Google Play upload key: set these (e.g. from GitHub secrets) to sign the Play bundle
        // with your own private key. Without them the Play bundle uses the public key above,
        // which is fine for testing but should not be your real upload key.
        create("upload") {
            val f = System.getenv("UPLOAD_STORE_FILE")
            if (f != null && file(f).exists()) {
                storeFile = file(f)
                storePassword = System.getenv("UPLOAD_STORE_PASSWORD")
                keyAlias = System.getenv("UPLOAD_KEY_ALIAS")
                keyPassword = System.getenv("UPLOAD_KEY_PASSWORD")
            } else {
                storeFile = rootProject.file("keystore/contour.jks")
                storePassword = "contoureq"
                keyAlias = "contour"
                keyPassword = "contoureq"
            }
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("contour") }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            testProguardFiles("proguard-test-rules.pro")
            signingConfig = signingConfigs.getByName("contour")
        }
        // Google Play: same as release, without the GitHub self-updater (Play policy).
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "SELF_UPDATE", "false")
            buildConfigField("boolean", "PRO_FREE", "false")
            signingConfig = signingConfigs.getByName("upload")
        }
        // Release, shrunk and optimised the same way, plus keeps for the test framework.
        create("releaseTest") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-releasetest.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=androidx.media3.common.util.UnstableApi")
    }
    // Emulator UI tests run against the release build: the exact APK that gets installed
    testBuildType = "releaseTest"

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }
    lint {
        // Media3's @UnstableApi (audio processors, renderers) is used on purpose in the player.
        disable += "UnsafeOptInUsageError"

        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Watchdog that restarts the EQ if the phone stops it in the background
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Contour Player
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    // Contour Pro: one-time purchase on Google Play
    implementation("com.android.billingclient:billing:8.3.0")
    implementation("androidx.media3:media3-extractor:1.5.1")
    // Pro engine setup without root
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Installs Compose's startup profiles on sideloaded installs: faster first launch
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // QR codes for sharing profiles
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0") { isTransitive = false }
    // Wear OS bridge (no-op on phones without a paired watch)
    implementation("com.google.android.gms:play-services-wearable:18.2.0")

    testImplementation("junit:junit:4.13.2")

    // On-emulator UI tests (run in CI)
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
