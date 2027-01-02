import java.util.Properties

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

val signing = Properties().apply { rootProject.file("signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "org.amigapocket"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "org.amigapocket"
        minSdk = 23
        targetSdk = 36
        versionCode = 5
        versionName = "1.3"
        // 64-bit only. x86_64 is for testing in an emulator on a PC: -Pabis=x86_64
        val abis = ((findProperty("abis") as String?) ?: "arm64-v8a").split(",")
        require(abis.all { it == "arm64-v8a" || it == "x86_64" }) { "Amiga Pocket is built for 64-bit Android only, not for $abis" }
        ndk { abiFilters += abis }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=none" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    if (signing.isNotEmpty()) signingConfigs.create("release") {
        storeFile = rootProject.file(signing.getProperty("file"))
        storePassword = signing.getProperty("password"); keyAlias = signing.getProperty("alias"); keyPassword = signing.getProperty("password")
    }
    buildTypes { release { isMinifyEnabled = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.pro"); signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { jniLibs.useLegacyPackaging = true } // smaller download; the core is unpacked at install
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("coreAssets"))
    lint { checkReleaseBuilds = false }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

// The core's drive sounds and licence come from the repository itself
val coreAssets = tasks.register<Copy>("coreAssets") {
    into(layout.buildDirectory.dir("coreAssets"))
    from("../../sources/uae_data") { include("*.wav"); into("uae_data") }
    from("../../COPYING") { rename { "LICENSE.txt" } }
}
tasks.named("preBuild") { dependsOn(coreAssets) }
