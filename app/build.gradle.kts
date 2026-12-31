import java.io.File
import java.util.Properties
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "org.imdtv.iptvtv"
    compileSdk = 35
    // Two newer libraries each carry this OSGi manifest: unused at runtime.
    packaging { resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF" }

    defaultConfig {
        // Keep the upstream Kotlin namespace so future changes are easy to merge.
        applicationId = "dk.valhallatv.app"
        // 25: Fire Stick 4K 1st gen (Fire OS 6 = Android 7.1) said "problem parsing the package" at 26 (#30).
        minSdk = 25
        targetSdk = 35
        versionCode = 30
        versionName = "1.3.3"
    }

    // Release key, kept outside the repo: ~/.config/iptv-tv/keystore.properties (storeFile, storePassword, keyAlias,
    // keyPassword), or the file named by the IPTV_KEYSTORE_PROPERTIES environment variable. Without it, release builds
    // are signed with the debug key so anyone can build; those can't update an install signed with the release key.
    val keystoreProps = File(System.getenv("IPTV_KEYSTORE_PROPERTIES")
        ?: "${System.getProperty("user.home")}/.config/iptv-tv/keystore.properties")
    val releaseKey = if (keystoreProps.isFile) Properties().apply { keystoreProps.inputStream().use(::load) } else null
    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey.getProperty("storeFile"))
            storePassword = releaseKey.getProperty("storePassword")
            keyAlias = releaseKey.getProperty("keyAlias")
            keyPassword = releaseKey.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        // TV testing only (assembleTvTest): release without R8, ~minutes instead of ~30. Same id and key, so install -r works over a release.
        // Never shipped: real releases and testers' APKs stay assembleRelease.
        create("tvTest") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true // java.time on Android 7.1
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    sourceSets {
        // Robolectric only sees merged app assets, not test assets; debug-only so release ships without them.
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }
}

// Robolectric 4.14 uses preinstrumented i7 jars. Keep these coordinates in sync with its DefaultSdkProvider
// and the API levels exercised by our tests (25, 28, 30, 34 and the target SDK 35).
// Resolve them through Gradle/Maven Central before starting tests, rather than Robolectric's separate runtime
// downloader. Separate configurations prevent Gradle selecting only one version of android-all-instrumented.
val robolectricSdkJars = listOf(
    "7.1.0_r7-robolectric-r1-i7",  // API 25
    "9-robolectric-4913185-2-i7",  // API 28
    "11-robolectric-6757853-i7",   // API 30
    "14-robolectric-10818077-i7",  // API 34
    "15-robolectric-12650502-i7",  // API 35
).map { version ->
    configurations.detachedConfiguration(dependencies.create("org.robolectric:android-all-instrumented:$version")).apply {
        isTransitive = false
    }
}
val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdks")
val prepareRobolectricSdkJars = tasks.register<Sync>("prepareRobolectricSdkJars") {
    group = "verification"
    description = "Resolves the Android framework jars needed by the complete Robolectric test suite"
    from(robolectricSdkJars)
    into(robolectricSdkDir)
}
tasks.withType<Test>().configureEach {
    dependsOn(prepareRobolectricSdkJars)
    // Robolectric resolves jars from this directory without network requests during test execution.
    systemProperty("robolectric.dependency.dir", robolectricSdkDir.get().asFile.absolutePath)
    testLogging {
        events("failed")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.tv.material)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.coroutines.android)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.datastore.preferences)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash) // DASH (.mpd) streams: iptv-org's BBC channels and some providers
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg)
    implementation(libs.work.runtime)
    implementation(libs.coil.compose)
    implementation(libs.smbj) // recordings on a network share
    implementation(libs.zxing.core) // QR code for the log page

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.room.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test) // touch gesture tests (Robolectric)
    debugImplementation(libs.compose.ui.test.manifest)
}
