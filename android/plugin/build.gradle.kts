import java.io.File
import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val releaseSigningDir = layout.buildDirectory.dir("signing").get().asFile

android {
    namespace = "com.vinext.tactile.plugin"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vinext.tactile.plugin"
        minSdk = 26
        targetSdk = 36
        versionCode = 6
        versionName = "2.2.0"
    }

    // MUST be signed with the EXACT SAME PKCS12 keystore as :app so
    // protectionLevel="signature" (SUBSTRATE_BRIDGE) binds Core <-> Plugin securely.
    val envKeystoreBase64: String? = System.getenv("KEYSTORE_BASE64")
        ?.replace("\\s+".toRegex(), "")
        ?.takeIf { it.isNotEmpty() }
    val envStorePassword: String? = System.getenv("KEYSTORE_PASSWORD")
        ?.trimEnd('\r', '\n')
        ?.takeIf { it.isNotEmpty() }
    val envKeyAlias: String? = System.getenv("KEY_ALIAS")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    val envKeyPassword: String? = System.getenv("KEY_PASSWORD")
        ?.trimEnd('\r', '\n')
        ?.takeIf { it.isNotEmpty() }

    require(envKeyPassword == null || envStorePassword == null || envKeyPassword == envStorePassword) {
        "JDK 17 PKCS12 requires KEY_PASSWORD == KEYSTORE_PASSWORD; refusing key rotation"
    }
    val releaseSigningConfig = if (envKeystoreBase64 != null && envStorePassword != null && envKeyAlias != null) {
        val keystoreFile = File(releaseSigningDir, "release.p12")
        val decodedBytes = Base64.getDecoder().decode(envKeystoreBase64)
        releaseSigningDir.mkdirs()
        if (!keystoreFile.exists() || !keystoreFile.readBytes().contentEquals(decodedBytes)) {
            keystoreFile.writeBytes(decodedBytes)
        }
        signingConfigs.create("release") {
            storeFile = keystoreFile
            storeType = "PKCS12"
            storePassword = envStorePassword
            keyAlias = envKeyAlias
            keyPassword = envKeyPassword ?: envStorePassword
        }
    } else {
        null
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            releaseSigningConfig?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Intentionally ZERO heavy dependencies (no AppCompat, no Material, no NDK) to stay < 300 KB.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
