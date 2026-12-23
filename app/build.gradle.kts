// The version comes from git, so Config shows the commit that was built: the name is the base version with the short
// commit (and `-dirty` for uncommitted tracked changes); the code is the commit count, which only grows. Without git
// (for example a source archive) the base name and code 1 are used.
fun gitOutput(vararg args: String): String? =
    runCatching {
        val process = ProcessBuilder(listOf("git") + args).directory(rootDir).start()
        val text =
            process.inputStream
                .bufferedReader()
                .use { it.readText() }
                .trim()
        if (process.waitFor() == 0) text.ifEmpty { null } else null
    }.getOrNull()

val baseVersionName = "0.2.0"
val gitCommit = gitOutput("rev-parse", "--short", "HEAD")
val gitDirty = gitOutput("status", "--porcelain", "--untracked-files=no")?.isNotEmpty() == true
val appVersionName = gitCommit?.let { "$baseVersionName-$it" + if (gitDirty) "-dirty" else "" } ?: baseVersionName
val appVersionCode = gitOutput("rev-list", "--count", "HEAD")?.toIntOrNull() ?: 1

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

detekt {
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
    parallel = true
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "org.dancesonic.player"
    compileSdk = 37
    // Compose 1.13 (BOM 2026.11.01) needs the 37.1 APIs or newer; 37.2 is the newest stable platform.
    compileSdkMinor = 2
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "org.dancesonic.player"
        minSdk = 29
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            // The time-stretch library (Signalsmith Stretch). Phones are ARM; x86_64 is for the emulator.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

// conscrypt-android carries only Android's native library. On the JVM of the unit tests it shadows Robolectric's
// conscrypt-openjdk-uber (the same org.conscrypt classes, with the Linux library), and every Robolectric test failed
// with "no conscrypt_jni in java.library.path". The tests use Robolectric's copy instead.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "org.conscrypt", module = "conscrypt-android")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)

    implementation(libs.media3.session)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.work.runtime.ktx)
    ksp(libs.room.compiler)

    implementation(libs.okhttp)
    // The TLS channel binding of the Studio network transport (#88) needs Conscrypt's keying-material exporter.
    implementation(libs.conscrypt.android)
    // Noise XX needs X25519, ChaCha20-Poly1305 and BLAKE2s; JCA has no BLAKE2s and no X25519 before API 33 (#88).
    implementation(libs.bouncycastle.bcprov)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization.converter)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.play.services.code.scanner)
    implementation(libs.zxing.core)
    // The in-app QR scanner for phones without Google Play services (#190): camera preview and frames.
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.turbine)
    testImplementation(libs.work.testing)
    androidTestImplementation(platform(libs.compose.bom))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
