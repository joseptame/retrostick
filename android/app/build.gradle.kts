import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Google OAuth client ("TVs and Limited Input devices", docs/google-cloud.md) and the signing key. Kept out of git:
// android/local.properties locally, environment variables in CI.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localValue(key: String, env: String) = localProps.getProperty(key) ?: System.getenv(env) ?: ""

android {
    namespace = "com.retrostick.launcher"
    compileSdk = 35

    // The launcher's own key (README 8.4): a stick only installs updates signed with the same one, so it lives
    // outside the repository, with a backup. Never Android's debug.keystore, which each PC makes anew.
    // Without it configured the code compiles, but no APK can be packaged.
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
        applicationId = "com.retrostick.launcher"
        // Font resources and Resources.getFont() need API 26; the stick runs API 28.
        minSdk = 26
        // Sideloaded on Android 9: targeting 28 keeps legacy external storage access.
        targetSdk = 28
        versionCode = 104
        versionName = "1.32.0"
        buildConfigField("String", "OAUTH_CLIENT_ID", "\"${localValue("retrostick.clientId", "RETROSTICK_CLIENT_ID")}\"")
        // RetroShop: the webapp whose catalog it shows (paired by QR, see api/pair.ts).
        buildConfigField("String", "WEBAPP_URL", "\"https://retrostick.vercel.app\"")
        buildConfigField("String", "OAUTH_CLIENT_SECRET", "\"${localValue("retrostick.clientSecret", "RETROSTICK_CLIENT_SECRET")}\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        // The published APK is the debug one (stick/publish-stick.mjs): both are signed with the same key
        debug {
            signingConfig = signingConfigs.getByName("retrostick")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("retrostick")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        // targetSdk 28 is intentional (see above); not published on Google Play.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}
