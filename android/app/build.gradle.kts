import java.io.File
import java.time.Duration
import java.util.Base64
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val releaseSigningDir = layout.buildDirectory.dir("signing").get().asFile

// Robolectric 4.14.1 uses these exact preinstrumented versions. API35 is also
// its compile-resource SDK, including when a test's runtime SDK is API26.
val robolectricVersion = "4.14.1"
val robolectricSdkVersions = linkedMapOf(
    26 to "8.0.0_r4-robolectric-r1-i7",
    30 to "11-robolectric-6757853-i7",
    31 to "12-robolectric-7732740-i7",
    34 to "14-robolectric-10818077-i7",
    35 to "15-robolectric-12650502-i7",
)
val robolectricSdkDirectory = layout.buildDirectory.dir("robolectric-sdks")
// Separate configurations are essential: one configuration with five versions
// of the same module would resolve only the highest version, dropping SDKs.
val robolectricSdkConfigurations = robolectricSdkVersions.map { (sdk, version) ->
    configurations.create("robolectricSdk$sdk") {
        isCanBeConsumed = false
        isCanBeResolved = true
        isTransitive = false
        resolutionStrategy.failOnVersionConflict()
    }.also { configuration ->
        dependencies.add(configuration.name, "org.robolectric:android-all-instrumented:$version")
    }
}
val prepareRobolectricSdks by tasks.registering(Sync::class) {
    group = "verification"
    description = "Stage all pinned Robolectric SDKs from Gradle's cache for the offline SDK resolver"
    from(robolectricSdkConfigurations)
    into(robolectricSdkDirectory)
    duplicatesStrategy = DuplicatesStrategy.FAIL
    inputs.property("robolectricVersion", robolectricVersion)
    doLast {
        val expected = robolectricSdkVersions.values.map { "android-all-instrumented-$it.jar" }.toSet()
        val jars = destinationDir.listFiles()?.filter { it.isFile } ?: emptyList()
        check(jars.map { it.name }.toSet() == expected) {
            "Missing or unexpected Robolectric SDKs: expected=$expected, actual=${jars.map { it.name }}"
        }
        jars.forEach { file ->
            check(file.canRead() && file.length() > 0) { "Unreadable/empty SDK: $file" }
            ZipFile(file).use { jar ->
                check(jar.getEntry("android/app/Activity.class") != null &&
                    jar.getEntry("android/os/Build.class") != null) { "Not an Android SDK JAR: $file" }
            }
            logger.lifecycle("Robolectric SDK staged: ${file.name} (${file.length()} bytes)")
        }
    }
}

android {
    namespace = "com.vinext.tactile"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.vinext.tactile"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "2.3.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=none")
                cFlags += listOf("-std=c11", "-O3", "-Wall", "-Wextra", "-Werror")
                cppFlags += listOf("-std=c++17", "-O3", "-fno-exceptions", "-fno-rtti")
            }
        }
    }

    // Release signing from environment variables (CI/CD & local release builds).
    // JDK 17+ PKCS12 requires identical storePassword and keyPassword.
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
        debug {
            isMinifyEnabled = false
        }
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

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    buildFeatures {
        viewBinding = false
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.jvmArgs("-noverify")
            }
        }
    }

    lint {
        abortOnError = false
        checkOnly += listOf("NewApi", "InlinedApi")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.input:input-motionprediction:1.0.0-beta04")

    // Tier 2: Robolectric unit SDKs 26/30/31/34/35; compileSdk36 is not runtime evidence.
    testImplementation("junit:junit:4.13.2")
    // Actual JSON runtime for plain-JVM loopback HTTP tests, never the Android mockable stub.
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:$robolectricVersion")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")

    // Tier 3: Real Android KVM emulator instrumented tests
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

tasks.withType<Test>().configureEach {
    // Resolve through Gradle (and setup-gradle's dependency cache) before any
    // test starts, then never let Robolectric download SDKs into its separate .m2.
    dependsOn(prepareRobolectricSdks)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricSdkDirectory.get().asFile.absolutePath)
    systemProperty("robolectric.usePreinstrumentedJars", "true")
    // Cache framework artifacts, not prior unit-test executions/results.
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Required unit gate must execute in this invocation") { true }
    // Keep a wedged test from consuming the whole job before report upload.
    timeout.set(Duration.ofMinutes(12))
    systemProperty("sun.net.client.defaultConnectTimeout", "20000")
    systemProperty("sun.net.client.defaultReadTimeout", "60000")
    testLogging {
        showStandardStreams = true
        events("started", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
