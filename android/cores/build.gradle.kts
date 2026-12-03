import java.util.Properties

plugins {
    id("com.android.application")
}

// The same signing key as the launcher (README 8.4), read the same way as in app/build.gradle.kts
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localValue(key: String, env: String) = localProps.getProperty(key) ?: System.getenv(env) ?: ""

// «RetroStick Núcleos»: no code, only the emulator cores as native libraries. Android extracts them to this app's
// lib folder, which every app may read and load (like WebView's libraries), so RetroArch loads a core from there by
// path (the launcher passes it, see Cores.kt) and nobody has to install cores inside RetroArch.
// The .so files come from libretro's buildbot: `node fetch-cores.mjs` (not in git).
android {
    namespace = "com.retrostick.cores"
    compileSdk = 35

    signingConfigs {
        create("retrostick") {
            val store = localValue("retrostick.storeFile", "RETROSTICK_STORE_FILE")
            if (store.isNotEmpty()) storeFile = file(store)
            storePassword = localValue("retrostick.storePassword", "RETROSTICK_STORE_PASSWORD")
            keyAlias = localValue("retrostick.keyAlias", "RETROSTICK_KEY_ALIAS")
            keyPassword = localValue("retrostick.keyPassword", "RETROSTICK_KEY_PASSWORD")
        }
    }

    defaultConfig {
        applicationId = "com.retrostick.cores"
        minSdk = 26
        targetSdk = 28
        versionCode = 2
        versionName = "2026.11.14"
        ndk { abiFilters += "armeabi-v7a" }
    }

    buildTypes {
        // The published APK is the debug one (stick/publish-stick.mjs)
        debug {
            signingConfig = signingConfigs.getByName("retrostick")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("retrostick")
        }
    }

    packaging {
        // Extracted to disk (not loaded from inside the APK): RetroArch needs a real file path.
        jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" }
    }

    lint {
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}
