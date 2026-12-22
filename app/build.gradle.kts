plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.aiceviri.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aiceviri.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "0.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Kalıcı imza: CI'da TERCUMO_KEYSTORE (dosya yolu) ve TERCUMO_KEYSTORE_PASSWORD verilirse
    // her APK aynı anahtarla imzalanır; böylece yeni sürüm eskisinin üzerine kurulabilir.
    // Anahtar depoda DEĞİL, GitHub Actions gizli değişkenlerinde durur.
    val tercumoKeystore = System.getenv("TERCUMO_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (tercumoKeystore != null) {
            create("tercumo") {
                storeFile = tercumoKeystore
                storePassword = System.getenv("TERCUMO_KEYSTORE_PASSWORD")
                keyAlias = "tercumo"
                keyPassword = System.getenv("TERCUMO_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (tercumoKeystore != null) signingConfig = signingConfigs.getByName("tercumo")
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (tercumoKeystore != null) "tercumo" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        abortOnError = false
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.okhttp)
    implementation(libs.mlkit.text.recognition)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)

    // Emülatör testleri (CI'da gerçek Android üzerinde)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.android)
}
