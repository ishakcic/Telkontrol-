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
        versionCode = 10300
        versionName = "1.3.0"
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
        create("shared") {
            storeFile = file(System.getenv("KEYSTORE_FILE") ?: "driodgpp-signing.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "driodgpp2026"
            keyAlias = System.getenv("KEY_ALIAS") ?: "driodgpp"
            keyPassword = System.getenv("KEY_PASSWORD") ?: "driodgpp2026"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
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
