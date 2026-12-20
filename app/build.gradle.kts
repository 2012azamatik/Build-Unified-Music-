// -------------------  app/build.gradle.kts  -------------------
plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("kapt")                     // нужен, если в дальнейшем будем использовать аннотации
    id("kotlin-parcelize")
}

android {
    namespace = "com.anyclaw.unifiedmusic"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.anyclaw.unifiedmusic"
        minSdk = 26
        targetSdk = 34
        versionCode = 1          // <‑‑ меняем, когда выпускаем новую версию
        versionName = "1.0"

        // Если понадобится multi‑dex
        multiDexEnabled = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Включаем Compose
    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.4.7"
    }

    // Убираем лишние файлы из APK (необязательно, но чисто)
    packaging {
        resources {
            excludes += ["META-INF/AL2.txt", "META-INF/assembly.txt", "META-INF/notice.html"]
        }
    }
}

// -------------------  зависимости  -------------------
dependencies {
    // ---------- Core ----------
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.6.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.6.2")

    // ---------- Compose ----------
    implementation("androidx.compose.ui:ui:1.6.8")
    implementation("androidx.compose.material3:material3:1.2.1")
    implementation("androidx.compose.ui:ui-tooling-preview:1.6.8")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.6.2")
    implementation("androidx.navigation:navigation-compose:2.7.6")

    // ---------- Media3 (ExoPlayer) ----------
    implementation("androidx.media3:media3-exoplayer:1.2.0")
    implementation("androidx.media3:media3-ui:1.2.0")
    implementation("androidx.media3:media3-session:1.2.0")
    implementation("androidx.media3:media3-artifact:1.2.0")   // optional, pulls common libs
    implementation("androidx.media3:media3-common:1.2.0")

    // ---------- Хранилище токенов ----------
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // ---------- Разрешения / WebView ----------
    implementation("androidx.browser:browser:1.6.0")
    implementation("com.google.android.material:material:1.11.0")

    // ---------- Сетевые запросы (Ktor) ----------
    implementation("io.ktor:ktor-client-android:2.3.7")
    implementation("io.ktor:ktor-client-core:2.3.7")

    // ---------- JSON ----------
    implementation("com.google.code.gson:gson:2.10.1")

    // ---------- Логирование ----------
    implementation("com.jakewharton.timber:timber:5.0.1")

    // ---------- UI‑layout (Flexbox) ----------
    implementation("com.squareup.flexbox:flexbox:3.0.0")

    // ---------- OkHttp (если понадобится) ----------
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
