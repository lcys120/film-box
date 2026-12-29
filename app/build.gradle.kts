import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing key lives OUTSIDE the repo/space. Point -Pfilmbox.keystore.properties=<path>
// at a properties file (storeFile/storePassword/keyAlias/keyPassword), or drop a
// gitignored keystore.properties in the project root. Without it, debug signing is used.
val keystoreProps = Properties()
val keystorePropsPath = (project.findProperty("filmbox.keystore.properties") as String?)
    ?: File(rootDir, "keystore.properties").absolutePath
val keystorePropsFile = File(keystorePropsPath)
val hasReleaseSigning = keystorePropsFile.exists()
if (hasReleaseSigning) {
    FileInputStream(keystorePropsFile).use { keystoreProps.load(it) }
}

android {
    namespace = "com.factory.filmbox"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.factory.filmbox"
        minSdk = 21
        targetSdk = 34
        versionCode = 13
        versionName = "2.1"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    lint { checkReleaseBuilds = false }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.compose.ui:ui:1.7.2")
    implementation("androidx.compose.foundation:foundation:1.7.2")
    implementation("androidx.compose.material3:material3:1.3.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.4.1") // RTSP 直播流
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("org.mozilla:rhino:1.7.15") // MPL-2.0, JS site engine
    implementation("org.jsoup:jsoup:1.17.2") // MIT, HTML parsing
    implementation("com.google.zxing:core:3.5.3") // Apache-2.0, QR code generation
}
