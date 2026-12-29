import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// The release key stays outside the repository. tools/make-keystore.ps1 makes it and writes down in keystore.properties where it is;
// its password is in no file at all: tools/release.ps1 asks for it and hands it over in FACEPLATE_KEY_PASSWORD.
val signing = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.bufferedReader()?.use(::load) }

android {
    namespace = "app.faceplate.player"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.faceplate.player"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        // the same as in :engine, so that no library brings a kind of device the engine is not built for
        ndk { abiFilters += (findProperty("abi") as String?)?.split(',') ?: listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (signing.containsKey("storeFile") && System.getenv("FACEPLATE_KEY_PASSWORD") != null) create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = System.getenv("FACEPLATE_KEY_PASSWORD")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = System.getenv("FACEPLATE_KEY_PASSWORD")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // The release build under another name and with a test key: for trying it out next to the real one.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            signingConfig = signingConfigs.getByName("debug")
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
    }
    sourceSets["main"].assets.directories.add(rootProject.file("skin/assets").path)
}

// The preview is downloaded as a plain APK, so its libraries are packed: a third of the size. The release leaves that to the store.
androidComponents { onVariants(selector().withBuildType("preview")) { it.packaging.jniLibs.useLegacyPackaging.set(true) } }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(project(":engine"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.core.ktx)
    implementation(libs.media3.session)
    implementation(libs.media3.common)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.compose.ui.test.manifest)
}
