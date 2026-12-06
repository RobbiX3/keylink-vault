plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.robbix3.keylink"
    compileSdk = 33

    defaultConfig {
        applicationId = "io.github.robbix3.keylink"
        minSdk = 21
        targetSdk = 33
        versionCode = 3
        versionName = "1.0.2"
    }

    signingConfigs {
        create("release") {
            storeFile = file("../keystore/keylink-release.jks")
            storePassword = System.getenv("KEYLINK_KS_PASS") ?: "keylink2026"
            keyAlias = "keylink"
            keyPassword = System.getenv("KEYLINK_KEY_PASS") ?: "keylink2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core:1.1.0")
    testImplementation("junit:junit:4.13.2")
}
