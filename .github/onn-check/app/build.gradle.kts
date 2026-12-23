plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.3.0"
}
val pad = layout.buildDirectory.dir("pad").get().asFile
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
    if (versionCode2()) {
        sourceSets["main"].jniLibs.srcDir(File(pad, "lib"))
        sourceSets["main"].assets.srcDir(File(pad, "assets"))
    }
}
fun versionCode2() = findProperty("vc") == "2"
if (versionCode2()) {
    val random = kotlin.random.Random(1)
    fun fill(file: File, noise: Int, zeros: Int) {
        file.parentFile.mkdirs()
        file.outputStream().buffered().use { out ->
            val mb = ByteArray(1 shl 20)
            repeat(noise) { random.nextBytes(mb); out.write(mb) }
            mb.fill(0)
            repeat(zeros) { out.write(mb) }
        }
    }
    fill(File(pad, "lib/x86/libpad.so"), 55, 65)
    fill(File(pad, "lib/x86_64/libother.so"), 1, 1)
    fill(File(pad, "assets/pad.bin"), 57, 0)
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
