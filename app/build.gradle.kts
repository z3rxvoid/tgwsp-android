import java.util.Properties

plugins {
    id("com.android.application")
    id("com.chaquo.python")
    id("org.jetbrains.kotlin.android")
}

val releaseStoreFilePath = System.getenv("TGWSP_RELEASE_STORE_FILE") ?: "signing/TGWSP-release.p12"
val releaseStorePassword = System.getenv("TGWSP_RELEASE_STORE_PASSWORD") ?: ""
val releaseKeyPassword = System.getenv("TGWSP_RELEASE_KEY_PASSWORD") ?: releaseStorePassword
val releaseKeyAlias = System.getenv("TGWSP_RELEASE_KEY_ALIAS") ?: "tgwsp"
val localProperties = Properties().apply {
    val propertiesFile = rootProject.file("local.properties")
    if (propertiesFile.isFile) propertiesFile.inputStream().use { load(it) }
}
val buildPythonPath = System.getenv("TGWSP_BUILD_PYTHON")
    ?: localProperties.getProperty("tgwsp.buildPython")

android {
    namespace = "org.flowseal.tgwsproxy"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.flowseal.tgwsproxy"
        minSdk = 24
        targetSdk = 35
        versionCode = 1801
        versionName = "18.1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    signingConfigs {
        create("release") {
            storeFile = file(releaseStoreFilePath)
            storeType = "PKCS12"
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }
}

chaquopy {
    defaultConfig {
            version = "3.11"
            buildPythonPath?.let { buildPython(it) }
            pip {
                install("httpx[http2]==0.28.1")
                install("cryptography==42.0.8")
                install("certifi")
            }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.0.21")
}
