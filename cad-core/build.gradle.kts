plugins {
  alias(libs.plugins.android.library)
}

val enableNativeDwg = providers.gradleProperty("enableNativeDwg").orNull == "true"
val enableLibreDwg = providers.gradleProperty("enableLibreDwg").orNull ?: "OFF"
val libredwgIncludeDir = providers.gradleProperty("libredwgIncludeDir").orNull.orEmpty()
val libredwgLibrary = providers.gradleProperty("libredwgLibrary").orNull.orEmpty()
val dwgAbiFilters = (providers.gradleProperty("dwgAbiFilters").orNull ?: "arm64-v8a")
  .split(",")
  .map { it.trim() }
  .filter { it.isNotEmpty() }

android {
  namespace = "com.paftacad.cadcore"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    minSdk = 24
    consumerProguardFiles("consumer-rules.pro")

    if (enableNativeDwg) {
      ndk {
        abiFilters += dwgAbiFilters
      }
      externalNativeBuild {
        cmake {
          cppFlags += listOf("-std=c++17", "-fexceptions")
          val cmakeArgs = mutableListOf("-DENABLE_LIBREDWG=$enableLibreDwg")
          if (libredwgIncludeDir.isNotEmpty()) {
            cmakeArgs += "-DLIBREDWG_INCLUDE_DIR=$libredwgIncludeDir"
          }
          if (libredwgLibrary.isNotEmpty()) {
            cmakeArgs += "-DLIBREDWG_LIBRARY=$libredwgLibrary"
          }
          arguments += cmakeArgs
        }
      }
    }
  }

  if (enableNativeDwg) {
    externalNativeBuild {
      cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
      }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
