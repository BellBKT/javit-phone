plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.javit.companion"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.javit.companion"
        minSdk = 26
        targetSdk = 35
        versionCode = 67
        versionName = "2.7.1"

        ndk {
            // 64-bit arm64-v8a only -> trims ~70MB of unused 32-bit binaries with 100% feature parity on modern phones
            abiFilters += listOf("arm64-v8a")
        }
    }

    androidResources {
        // Required so Gradle packages Godot 4 embedded project files inside src/main/assets/
        ignoreAssetsPattern = "!.svn:!.git:!.gitignore:!.ds_store:!*.scc:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    // Release signing comes only from the environment (CI secrets); never from a file in the repo.
    // Debug fallback uses a deterministic debug.keystore so CI debug APKs can always update in-place.
    val keystorePath = System.getenv("JAVIT_KEYSTORE_FILE")
    signingConfigs {
        getByName("debug") {
            val sharedDebug = file("debug.keystore")
            if (sharedDebug.exists()) {
                storeFile = sharedDebug
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        if (keystorePath != null) create("release") {
            storeFile = file(keystorePath)
            storePassword = System.getenv("JAVIT_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("JAVIT_KEY_ALIAS")
            keyPassword = System.getenv("JAVIT_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.01.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Google Filament 3D Renderer (Lightweight fallback engine)
    val filamentVersion = "1.56.0"
    implementation("com.google.android.filament:filament-android:$filamentVersion")
    implementation("com.google.android.filament:filament-utils-android:$filamentVersion")
    implementation("com.google.android.filament:gltfio-android:$filamentVersion")

    // Godot Engine 4.4 Android Library (Option 2: AAA 3D Robot Stage — AnimationTree, LookAtModifier3D, Bloom, Particles)
    implementation("org.godotengine:godot:4.4.1.stable")

    // Google Media3 ExoPlayer RTSP for EZVIZ C6N / Hikvision LAN IP Cameras (~3MB, lazy-loaded 0 MB idle)
    val media3Version = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3Version")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
