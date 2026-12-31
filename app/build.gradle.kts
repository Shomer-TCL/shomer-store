plugins {
    id("com.android.application")
}

fun prop(name: String): String = (project.findProperty(name) as String?)?.trim() ?: ""

android {
    namespace = "com.shomer.store"
    compileSdk = 36
    // The isolated artifact QA workflow instruments the same release APK retained for signing.
    if (prop("STORE_RELEASE_NATIVE_TEST") == "true") testBuildType = "release"

    defaultConfig {
        applicationId = "com.shomer.store"
        testInstrumentationRunner = "com.shomer.store.ParentalInstrumentation"
        minSdk = 30
        // 29 keeps legacy file access (requestLegacyExternalStorage) so the local APK picker can read
        // /sdcard/Download on Android 11 without the all-files permission.
        targetSdk = 29
        versionCode = prop("VERSION_CODE").toInt()
        versionName = prop("VERSION_NAME")

        buildConfigField("String", "ALLOWED_CERT_SHA256", "\"${prop("STORE_ALLOWED_CERT_SHA256").lowercase().replace(":", "")}\"")
        buildConfigField("String", "RELEASES_REPO", "\"${prop("STORE_RELEASES_REPO")}\"")
        buildConfigField("String", "API_BASE", "\"${prop("STORE_API_BASE")}\"")
        buildConfigField("String", "INDEX_PUBKEY", "\"${prop("STORE_INDEX_PUBKEY")}\"")
        buildConfigField("String", "PROTECTED_PACKAGES", "\"${prop("STORE_PROTECTED_PACKAGES")}\"")
    }

    signingConfigs {
        create("store") {
            // Defaults to the dev (debug) key. Release builds for the ROM pass the production key
            // through these environment variables on the offline signing machine.
            val home = System.getProperty("user.home")
            storeFile = file(System.getenv("STORE_KEYSTORE") ?: "$home/.android/debug.keystore")
            storePassword = System.getenv("STORE_KEYSTORE_PASSWORD") ?: "android"
            keyAlias = System.getenv("STORE_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("STORE_KEY_PASSWORD") ?: "android"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("store")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("store")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += setOf("META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

base {
    archivesName.set("shomer-store")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    // Verifies APK signatures (v1/v2/v3) on the device before anything is installed.
    implementation("com.android.tools.build:apksig:9.4.1")
}
