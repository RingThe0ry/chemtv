plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "1.9.24"
}

val feedToken: String = (findProperty("feedToken") as String?) ?: ""
val feedRepo: String = (findProperty("feedRepo") as String?) ?: "RingThe0ry/chemtv"
val buildNumber: Int = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "dev.chemtv"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.chemtv.screensaver"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        buildConfigField("String", "FEED_TOKEN", "\"$feedToken\"")
        buildConfigField("String", "FEED_REPO", "\"$feedRepo\"")
    }

    // Personal, private-repo signing key so updates install over the previous build.
    signingConfigs {
        create("chemtv") {
            storeFile = file("signing.jks")
            storePassword = "chemtvpass"
            keyAlias = "chemtv"
            keyPassword = "chemtvpass"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("chemtv")
        }
    }

    buildFeatures {
        buildConfig = true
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
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
