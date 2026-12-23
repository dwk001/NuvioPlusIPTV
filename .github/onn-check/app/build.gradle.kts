plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.3.0"
}
val big = findProperty("vc") == "2"
android {
    namespace = "com.nuvio.tv"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.onncheck"
        minSdk = 24
        targetSdk = 35
        versionCode = (findProperty("vc") as String).toInt()
        versionName = "$versionCode"
    }
    buildFeatures { buildConfig = true }
    packaging { jniLibs { useLegacyPackaging = true } }
    androidResources { noCompress += "bin" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    sourceSets["main"].java.srcDirs("src/main/java", "real")
    // Version 2 is as large as the real 32-bit release: 119 MB, with about 125 MB of libraries once unpacked.
    if (big) {
        sourceSets["main"].jniLibs.srcDir(file("pad/lib"))
        sourceSets["main"].assets.srcDir(file("pad/assets"))
    }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
