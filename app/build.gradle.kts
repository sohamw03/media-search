import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The phone build is ARM-only: x86/x86_64 native libraries never run there and add about 81 MB to
// every APK. Pass -PmediaSearchIncludeEmulatorAbis=true (both build scripts expose it as
// -IncludeEmulatorAbis) when an APK has to run on an x86 emulator, for example for a demo video.
val includeEmulatorAbis =
  providers.gradleProperty("mediaSearchIncludeEmulatorAbis").map { it.toBoolean() }.orElse(false)

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

android {
  namespace = "com.sohamw03.mediasearch"
  compileSdk { this.version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "com.sohamw03.mediasearch"
    minSdk = 31
    targetSdk = 37
    versionCode = 1
    versionName = "0.1.0"
    // x86/x86_64 native libraries (about 81 MB of the APK) can never run on the phones this app
    // targets and only make every install and update slower.
    ndk {
      abiFilters +=
        if (includeEmulatorAbis.get()) {
          listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        } else {
          listOf("arm64-v8a", "armeabi-v7a")
        }
    }
  }

  buildTypes {
    debug {
      isMinifyEnabled = false
    }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("debug")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures { compose = true }
  packaging { jniLibs { pickFirsts.add("**/liblitertlm_jni.so") } }
}

kotlin {
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_11)
    freeCompilerArgs.addAll("-Xskip-metadata-version-check")
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.ui)
  implementation(libs.androidx.ui.graphics)
  implementation(libs.androidx.ui.tooling.preview)
  implementation(libs.androidx.material3)
  implementation(libs.androidx.material.icons.extended)
  implementation(libs.androidx.work.runtime)
  implementation(libs.camerax.core)
  implementation(libs.camerax.camera2)
  implementation(libs.camerax.lifecycle)
  // camera-view is intentionally absent: the app draws analysis frames itself and never uses
  // PreviewView/CameraController. It also pulls in camera-video transitively.
  implementation(libs.media3.exoplayer)
  implementation(libs.media3.ui)
  implementation(libs.tflite)
  implementation(libs.tflite.gpu)
  implementation(libs.tflite.support)
  implementation(libs.litertlm)
  implementation(libs.tasks.retrieval)
  debugImplementation(libs.androidx.ui.tooling)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
