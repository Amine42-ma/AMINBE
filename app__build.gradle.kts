plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.basira.assistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.basira.assistant"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
    }

    // Fixed key so every build can be installed over the previous one.
    // For personal sideloading only; use a private key if you ever publish on Google Play.
    signingConfigs {
        create("basira") {
            storeFile = file("basira.jks")
            storeType = "pkcs12"
            storePassword = "basira-sideload"
            keyAlias = "basira"
            keyPassword = "basira-sideload"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("basira")
        }
        debug {
            signingConfig = signingConfigs.getByName("basira")
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
}
