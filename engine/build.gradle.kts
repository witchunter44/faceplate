import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
}

// Where tools/build-ffmpeg.sh and tools/build-deps.sh put the native libraries: faceplate.native in local.properties,
// or the NATIVE_DIR environment variable
val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load) }
val nativeDir: String = local.getProperty("faceplate.native") ?: System.getenv("NATIVE_DIR") ?: "${System.getProperty("user.home")}/faceplate-native"

android {
    namespace = "app.faceplate.engine"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "28.2.13676358"
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        // -Pabi=x86_64 builds for one kind of device only, which is quicker while developing
        ndk { abiFilters += (findProperty("abi") as String?)?.split(',') ?: listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild {
            cmake { arguments += listOf("-DFACEPLATE_NATIVE=$nativeDir", "-DANDROID_STL=c++_static") }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.core.ktx)
}
