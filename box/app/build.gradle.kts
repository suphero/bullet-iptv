plugins { id("com.android.application") }

android {
    sourceSets["main"].assets.srcDir("../../phone/words")
    namespace = "ev.iptv.box"
    compileSdk = 36
    defaultConfig {
        applicationId = "ev.iptv.box"
        minSdk = 28
        targetSdk = 28 // the box runs Android 9 and nothing newer
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += "armeabi-v7a"; if (providers.gradleProperty("emulator").isPresent) abiFilters += "arm64-v8a" }
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    lint { checkReleaseBuilds = false }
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
