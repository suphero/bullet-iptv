plugins { id("com.android.application") }

android {
    namespace = "ev.iptv.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "ev.iptv.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        // Words for measuring in the start intent are heard only in a build made with -Pmeasure=true.
        buildConfigField("boolean", "MEASURE", (findProperty("measure") ?: "false").toString())
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { buildConfig = true }
    // The player is the box's.
    sourceSets["main"].kotlin.srcDir("../../../box/app/src/main/java/ev/iptv/box/play")
    sourceSets["main"].assets.srcDirs("../../assets", "../../words")
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("androidx.activity:activity:1.10.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-ui:1.11.2")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")
    implementation("com.google.zxing:core:3.5.3")
}
