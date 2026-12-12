plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.memorec.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.memorec.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 32
        versionName = "5.7.2"
    }

    // Fixed signing key from GitHub Actions secrets, so updates install over the old app.
    // Without the secrets the normal (changing) debug key is used.
    val ks = rootProject.file("signing.jks")
    val ksPass = System.getenv("SIGNING_PASS")
    signingConfigs {
        if (ks.exists() && !ksPass.isNullOrEmpty()) {
            create("fixed") {
                storeFile = ks
                storePassword = ksPass
                keyAlias = "memorec"
                keyPassword = ksPass
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("fixed")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
    }
    packaging {
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "**/*.proto", "lib/x86_64/darwin/**")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    // only for the BIP39 English word list file inside it (no other bitcoinj code is used)
    implementation("org.bitcoinj:bitcoinj-core:0.16.2") { isTransitive = false }
}
