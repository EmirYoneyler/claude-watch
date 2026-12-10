import java.util.Properties

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.emir.watchbttest"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.emir.watchbttest"
        minSdk = 24
        targetSdk = 37
        // GitHub Actions derlerken sürüm numarasını kendisi verir (bkz. .github/workflows/build.yml)
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "1.$versionCode"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "ANTHROPIC_API_KEY", "\"${localProps.getProperty("ANTHROPIC_API_KEY", "")}\"")
        // Huawei uygulama kimliği (AGC -> proje ayarları -> App ID). Wear Engine izni bununla doğrulanır.
        manifestPlaceholders["hmsAppId"] = localProps.getProperty("HMS_APP_ID", "")
        buildConfigField("String", "LIVE_VOICE_API_KEY", "\"${localProps.getProperty("LIVE_VOICE_API_KEY", "")}\"")
        // Olay kapısı (events/): ntfy sunucusu, tahmin edilemez konu adı ve HMAC gizli anahtarı. Anahtar boşsa kapı hiç açılmaz.
        buildConfigField("String", "EVENT_SERVER", "\"${localProps.getProperty("EVENT_SERVER", "https://ntfy.sh")}\"")
        buildConfigField("String", "EVENT_TOPIC", "\"${localProps.getProperty("EVENT_TOPIC", "")}\"")
        buildConfigField("String", "EVENT_SECRET", "\"${localProps.getProperty("EVENT_SECRET", "")}\"")
        buildConfigField("String", "GITHUB_TOKEN", "\"${localProps.getProperty("GITHUB_TOKEN", "")}\"")
    }
    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // Jarvis'in "elleri" (küçük JS betikleri) ayrı bir süreçteki yalıtılmış JS motorunda çalışır
    implementation("androidx.javascriptengine:javascriptengine:1.1.1")
    // Canlı ses (voice/LiveVoice.kt): WebSocket istemcisi
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.huawei.hms:wearengine:5.0.1.302")
    // Gmail salt-okunur izni için Google Identity Services AuthorizationClient
    implementation("com.google.android.gms:play-services-auth:21.6.0")
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}