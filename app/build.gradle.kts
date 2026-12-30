plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

android {
  namespace = "com.smashsus.kern"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.smashsus.kern"
    minSdk = 26
    targetSdk = 36
    versionCode = 2
    versionName = "0.2.0"
  }

  signingConfigs {
    create("release") {
      // Use the upload key when its secrets are configured; otherwise sign with the
      // shared debug keystore committed to the repo so every build shares one signature.
      val envPath = System.getenv("KEYSTORE_PATH")
      val envStore = System.getenv("STORE_PASSWORD")
      val envKey = System.getenv("KEY_PASSWORD")
      if (!envPath.isNullOrBlank() && !envStore.isNullOrBlank() && !envKey.isNullOrBlank()) {
        storeFile = file(envPath)
        storePassword = envStore
        keyAlias = "upload"
        keyPassword = envKey
      } else {
        storeFile = file("${rootDir}/debug.keystore")
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
      }
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  buildFeatures {
    compose = true
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.kotlinx.coroutines.android)
  testImplementation(libs.junit)
  debugImplementation(libs.androidx.compose.ui.tooling)
}
