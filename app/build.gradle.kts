import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Updates only install over the old app when they are signed with the same key, so keep the keystore.
val signing = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "com.macrotrack.app"
    compileSdk = 36
    defaultConfig {
        // Someone else has the first ID on Google Play. Phones that have that copy get it once more, to save a backup from: gradle -PolderCopy
        val older = providers.gradleProperty("olderCopy").isPresent
        applicationId = if (older) "com.macrotrack.app" else "cloud.hurm.macrotrack"
        manifestPlaceholders["label"] = if (older) "MacroTrack (old)" else "MacroTrack"
        minSdk = 26
        targetSdk = 36
        versionCode = 28
        versionName = "1.27"
        // Every current phone; leaves out emulator-only builds of the camera libraries.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    if (signing != null) signingConfigs.create("release") {
        storeFile = rootProject.file(signing.getProperty("storeFile"))
        storePassword = signing.getProperty("password")
        keyAlias = signing.getProperty("alias")
        keyPassword = signing.getProperty("password")
    }
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        signingConfig = signingConfigs.findByName("release")
    }
    buildFeatures.compose = true
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    testOptions.unitTests.isIncludeAndroidResources = true
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.camera:camera-camera2:1.5.1")
    implementation("androidx.camera:camera-lifecycle:1.5.1")
    implementation("androidx.camera:camera-view:1.5.1")
    // Bundled models: both work offline and without Google Play services.
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Reads what watches and smart scales leave in Android's shared health store.
    implementation("androidx.health.connect:connect-client:1.1.0")
    // Health Connect swaps out a small part of Guava that the camera code needs, so all of it has to be there.
    implementation("com.google.guava:guava:31.1-android")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
