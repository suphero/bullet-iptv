plugins { id("com.android.application") }

// -Pstore=N makes build N for Google Play. The phone and tablet app and the TV app share one id there, so their numbers never meet.
val store = providers.gradleProperty("store").isPresent

android {
    // The key for Google Play comes from the environment (store.env, which Git ignores); without it the bundle stays unsigned.
    val key = System.getenv("PLAY_KEYSTORE")
    if (store && key != null) signingConfigs.create("play") {
        storeFile = file(key); storePassword = System.getenv("PLAY_KEYSTORE_PASSWORD"); keyAlias = "upload"; keyPassword = storePassword
    }
    sourceSets["main"].assets.srcDirs("../../phone/words", "../../phone/assets")
    namespace = "ev.iptv.box"
    compileSdk = 36
    defaultConfig {
        applicationId = if (store) "com.bulletiptv.app" else "ev.iptv.box"
        minSdk = 28
        targetSdk = 34
        versionCode = if (store) 2000 + providers.gradleProperty("store").get().toInt() else 1
        versionName = System.getenv("BULLET_VERSION") ?: file("../../VERSION").readText().trim()
        ndk { abiFilters += "armeabi-v7a"; if (store || providers.gradleProperty("emulator").isPresent) abiFilters += "arm64-v8a" }
        // At home the box brings the app up by itself after a power cut. An app from the store must not do that.
        manifestPlaceholders["boot"] = !store
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "shrink.pro")
            signingConfig = if (store) signingConfigs.findByName("play") else signingConfigs.getByName("debug")
        }
    }
    lint { checkReleaseBuilds = false }
    // The list part for this Mac, see tv/native/build.sh.
    testOptions.unitTests.isReturnDefaultValues = true // android.util.Log
    testOptions.unitTests.all { it.systemProperty("java.library.path", file("../../tv/native/gen").path); it.inputs.files(file("../../tv/native/gen/libtvlist.dylib")) }
}

dependencies {
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1") // MPEG layer 2, AC3 and E-AC3 sound
    implementation("com.google.zxing:core:3.6.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517") // the one in android.jar is empty
}
