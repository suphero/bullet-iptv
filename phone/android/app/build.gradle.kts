plugins { id("com.android.application") }

// -Pstore=N makes build N for Google Play. The phone and tablet app and the TV app share one id there, so their numbers never meet.
val store = providers.gradleProperty("store").isPresent

android {
    // The key for Google Play comes from the environment (store.env, which Git ignores); without it the bundle stays unsigned.
    val key = System.getenv("PLAY_KEYSTORE")
    if (store && key != null) signingConfigs.create("play") {
        storeFile = file(key); storePassword = System.getenv("PLAY_KEYSTORE_PASSWORD"); keyAlias = "upload"; keyPassword = storePassword
    }
    namespace = "ev.iptv.app"
    compileSdk = 36
    defaultConfig {
        applicationId = if (store) "com.bulletiptv.app" else "ev.iptv.app"
        minSdk = 29
        targetSdk = 36
        versionCode = if (store) 1000 + providers.gradleProperty("store").get().toInt() else 1
        versionName = System.getenv("BULLET_VERSION") ?: file("../../../VERSION").readText().trim()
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
            isDebuggable = providers.gradleProperty("open").isPresent // -Popen: an emulator may look into its files
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "shrink.pro")
            signingConfig = if (store) signingConfigs.findByName("play") else signingConfigs.getByName("debug")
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
