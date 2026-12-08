import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Nilai publik app dibaca dari local.properties (tidak di-commit). Lihat README.
// JANGAN isi service role key / Gemini / ORS / Firebase admin di sini: semuanya ikut ke APK.
val local = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun prop(name: String, default: String = "") = "\"" + (local.getProperty(name) ?: default) + "\""

android {
    namespace = "id.its.lumi"
    compileSdk = 35

    defaultConfig {
        applicationId = "id.its.lumi"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.2.0"
        buildConfigField("String", "API_BASE_URL", prop("lumi.apiBaseUrl", "http://10.0.2.2:3000"))
        buildConfigField("String", "SUPABASE_URL", prop("lumi.supabaseUrl"))
        buildConfigField("String", "SUPABASE_ANON_KEY", prop("lumi.supabaseAnonKey"))
        buildConfigField("String", "TILE_URL", prop("lumi.tileUrl", "https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
        resourceConfigurations += listOf("id", "en")
    }

    buildTypes {
        release {
            // R8 + resource shrinking: target APK di bawah 1 MB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Untuk demo kelas: tanda tangan debug. Ganti dengan keystore sendiri sebelum rilis publik.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        resources.excludes += listOf("META-INF/*.kotlin_module", "kotlin/**", "DebugProbesKt.bin", "META-INF/*.version")
    }
}

// Sengaja tanpa dependensi: tidak ada AndroidX, Compose, atau library peta.
dependencies {}
