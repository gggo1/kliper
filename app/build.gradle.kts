plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.kliper"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.kliper"
        minSdk = 29
        targetSdk = 34
        versionCode = 50
        versionName = "1.39"
    }
    // Ключ подписи берётся только из секретов GitHub (KLIPER_KEYSTORE и пароли в окружении).
    // Если ключа нет (например, у тех, кто собирает свой форк), APK подписывается отладочным ключом.
    val envKs = System.getenv("KLIPER_KEYSTORE")?.takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.exists() }
    val releaseKs: File? = envKs
    signingConfigs {
        if (releaseKs != null) {
            create("kliper") {
                storeFile = releaseKs
                storePassword = System.getenv("KLIPER_STORE_PASSWORD")?.takeIf { it.isNotEmpty() } ?: ""
                keyAlias = System.getenv("KLIPER_KEY_ALIAS")?.takeIf { it.isNotEmpty() } ?: "kliper"
                keyPassword = System.getenv("KLIPER_KEY_PASSWORD")?.takeIf { it.isNotEmpty() } ?: ""
            }
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (releaseKs != null) signingConfigs.getByName("kliper") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES", "META-INF/AL2.0", "META-INF/LGPL2.1")
        }
    }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation(project(":lib"))
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.apache.commons:commons-compress:1.26.2")
    val media3 = "1.4.1"
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
}
