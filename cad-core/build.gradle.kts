plugins {
  alias(libs.plugins.android.library)
}

val enableNativeDwg = providers.gradleProperty("enableNativeDwg").orNull == "true"

android {
  namespace = "com.paftacad.cadcore"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    minSdk = 24
    consumerProguardFiles("consumer-rules.pro")

    if (enableNativeDwg) {
      externalNativeBuild {
        cmake {
          cppFlags += listOf("-std=c++17", "-fexceptions")
          arguments += listOf(
            "-DENABLE_LIBREDWG=${providers.gradleProperty("enableLibreDwg").orNull ?: "OFF"}",
          )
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
