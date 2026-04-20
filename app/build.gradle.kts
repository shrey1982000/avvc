plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.hci.android.rollingthunder.ui.aavrtivideovcall"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "com.hci.android.rollingthunder.ui.aavrtivideovcall"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64"))
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        jniLibs.pickFirsts.add("lib/armeabi-v7a/libc++_shared.so")
        jniLibs.pickFirsts.add("lib/arm64-v8a/libc++_shared.so")
        jniLibs.pickFirsts.add("lib/x86/libc++_shared.so")
        jniLibs.pickFirsts.add("lib/x86_64/libc++_shared.so")
        jniLibs.pickFirsts.add("lib/armeabi-v7a/libmediasoupclient.so")
        jniLibs.pickFirsts.add("lib/arm64-v8a/libmediasoupclient.so")
        jniLibs.pickFirsts.add("lib/x86/libmediasoupclient.so")
        jniLibs.pickFirsts.add("lib/x86_64/libmediasoupclient.so")
    }
    buildFeatures{
        viewBinding = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }

}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.constraintlayout)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)



    //implementation("io.github.haiyangwu:mediasoup-client:3.4.0")

    //implementation(project(":app:libs:mediasfu-mediasoup-client-android"))

    //implementation("org.mediasoup.droid:mediasoup-client:3.7.4")
    //implementation(project(":mediasoup-client-android"))
    implementation(project(":mediasoup-client"))
    //implementation("io.github.crow-misia.libmediasoup-android:libmediasoup-android:0.21.0")
    implementation("com.google.android.material:material:1.9.0")

    // Socket.IO + OkHttp
    //xd
    implementation("io.socket:socket.io-client:2.1.0") {
        exclude(group = "org.json", module = "json")
    }
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.airbnb.android:lottie:6.4.0")
    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Stream WebRTC - Keep this as the WebRTC provider
    // implementation("io.getstream:stream-webrtc-android:1.3.10")

    // JSON
    implementation("org.json:json:20231013")
}
// app/build.gradle.kts

