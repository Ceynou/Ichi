plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

/** Major.minor.patch, from gradle.properties. */
val version = providers.gradleProperty("ichi.version").get()

/** The release key, which only the release workflow and its owner have. Everyone else signs with their own debug key. */
val releaseKey = providers.environmentVariable("ICHI_KEYSTORE").orNull

android {
  namespace = "com.ichi.game"
  compileSdk = 37
  defaultConfig {
    applicationId = "com.ichi.game"
    minSdk = 26
    targetSdk = 37
    // 1.2.3 is 10203, so a newer version always replaces an older one.
    versionCode = version.split(".").map(String::toInt).let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }
    versionName = version
  }

  signingConfigs {
    if (releaseKey != null) create("release") {
      storeFile = file(releaseKey)
      storePassword = providers.environmentVariable("ICHI_KEYSTORE_PASSWORD").get()
      keyAlias = "ichi"
      keyPassword = storePassword
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
      signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug")
    }
    // As fast as a release, with the demo scenes of a debug build. For measuring.
    create("perf") {
      initWith(getByName("release"))
      matchingFallbacks += "release"
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }

  sourceSets.getByName("perf") {
    kotlin.directories += "src/debug/kotlin"
    manifest.srcFile("src/debug/AndroidManifest.xml")
  }

  testOptions {
    unitTests.isIncludeAndroidResources = true
    unitTests.all { it.maxHeapSize = "2g"; it.maxParallelForks = 2 }
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)

  implementation(project(":core"))

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests, including UI tests on Robolectric
  testImplementation(composeBom)
  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.test.ext.junit)
}
