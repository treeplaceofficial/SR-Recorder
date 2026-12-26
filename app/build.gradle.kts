import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The signing key lives outside the repository: keystore.properties (ignored by git) or environment variables
// SR_KEYSTORE, SR_KEYSTORE_PASSWORD, SR_KEY_ALIAS, SR_KEY_PASSWORD. Without them the release build is left unsigned.
val keyProps = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
fun key(prop: String, env: String): String? = keyProps.getProperty(prop) ?: System.getenv(env)
val keyFile = key("storeFile", "SR_KEYSTORE")
val signed = keyFile != null && key("storePassword", "SR_KEYSTORE_PASSWORD") != null

android {
    namespace = "com.zenkai.recorder"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.zenkai.recorder"
        minSdk = 26
        targetSdk = 37
        versionCode = 10904
        versionName = "1.4.4"
    }
    androidResources {
        localeFilters += listOf(
            "en", "zh-rCN", "hi", "es", "ar", "fr", "bn", "pt-rBR", "in", "ur",
            "ru", "de", "ja", "pa-rIN", "mr", "it", "tr", "ko", "vi", "th",
        )
        generateLocaleConfig = true
    }
    signingConfigs {
        create("release") {
            if (signed) {
                storeFile = rootProject.file(keyFile!!)
                storePassword = key("storePassword", "SR_KEYSTORE_PASSWORD")
                keyAlias = key("keyAlias", "SR_KEY_ALIAS")
                keyPassword = key("keyPassword", "SR_KEY_PASSWORD")
                // v2 and v3 together: v3 lets the key be rotated later without reinstalling (Android 9 and newer).
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signed) signingConfig = signingConfigs.getByName("release")
        }
        debug { applicationIdSuffix = ".debug"; versionNameSuffix = "-debug" }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin", "kotlin-tooling-metadata.json") } }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    testOptions { unitTests.isReturnDefaultValues = true }
    // Existing findings are frozen in lint-baseline.xml; any new lint error fails the build (and CI).
    lint { baseline = file("lint-baseline.xml"); abortOnError = true; checkReleaseBuilds = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-service:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-muxer:1.11.1")
    implementation("androidx.camera:camera-core:1.5.1")
    implementation("androidx.camera:camera-camera2:1.5.1")
    implementation("androidx.camera:camera-lifecycle:1.5.1")
    implementation("androidx.camera:camera-view:1.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
}
