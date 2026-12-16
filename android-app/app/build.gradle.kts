plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.droidlink.remote"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.droidlink.remote"
        minSdk = 26
        targetSdk = 34
        versionCode = 20209
        versionName = "2.2.9"
    }

    flavorDimensions += "role"
    productFlavors {
        create("controller") {
            dimension = "role"
            applicationId = "com.droidlink.controller"
            resValue("string", "app_name", "DriodGPP Kontrol")
            buildConfigField("String", "APP_ROLE", "\"controller\"")
            buildConfigField("String", "APP_TITLE", "\"DriodGPP Kontrol\"")
        }
        create("server") {
            dimension = "role"
            applicationId = "com.droidlink.server"
            resValue("string", "app_name", "DriodGPP Server")
            buildConfigField("String", "APP_ROLE", "\"server\"")
            buildConfigField("String", "APP_TITLE", "\"DriodGPP Server\"")
        }
    }

    signingConfigs {
        val ksPath = System.getenv("KEYSTORE_FILE")
        val ksPass = System.getenv("KEYSTORE_PASSWORD")
        val kAlias = System.getenv("KEY_ALIAS")
        val kPass = System.getenv("KEY_PASSWORD")
        if (!ksPath.isNullOrBlank() && !ksPass.isNullOrBlank() && !kAlias.isNullOrBlank() && !kPass.isNullOrBlank()) {
            create("shared") {
                storeFile = file(ksPath)
                storePassword = ksPass
                keyAlias = kAlias
                keyPassword = kPass
            }
        } else if (file("driodgpp-release.jks").exists()) {
            create("shared") {
                storeFile = file("driodgpp-release.jks")
                storePassword = "driodgpp2026"
                keyAlias = "driodgpp"
                keyPassword = "driodgpp2026"
            }
        }
    }

    buildTypes {
        val sharedSigning = signingConfigs.findByName("shared")
        debug {
            if (sharedSigning != null) {
                signingConfig = sharedSigning
            }
        }
        release {
            isMinifyEnabled = false
            signingConfig = sharedSigning ?: signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("io.github.webrtc-sdk:android:137.7151.03")
}
