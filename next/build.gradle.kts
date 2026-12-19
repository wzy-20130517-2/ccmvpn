plugins { id("com.android.application") }

android {
    namespace = "com.ccm.vpn.next"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.ccm.vpn.next"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets { getByName("main").assets.setSrcDirs(emptyList<String>()) }
    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.keepDebugSymbols += "**/libcloudflared.so"
    }
}

dependencies {
    implementation(files("libs/hevtunnel-1.0.0.aar"))
    testImplementation("junit:junit:4.13.2")
}
