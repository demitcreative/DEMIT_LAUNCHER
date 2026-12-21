plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.bos.demit.launcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.bos.demit.launcher"
        minSdk = 24
        targetSdk = 34
        versionCode = 10
        versionName = "1.1.0"
    }

    signingConfigs {
        create("release") {
            storeFile = file("demit_release.jks")
            storePassword = System.getenv("KEYSTORE_PASS") ?: "demit123"
            keyAlias = System.getenv("KEY_ALIAS") ?: "demitkey"
            keyPassword = System.getenv("KEY_PASS") ?: "demit123"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("release")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    applicationVariants.all {
        outputs.all {
            val out = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            out.outputFileName = "DEMIT_LAUNCHER_V${versionName}.apk"
        }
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
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
}
