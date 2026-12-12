import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.net.HttpURLConnection
import java.net.URI

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.vaultshot.app"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.vaultshot.app"
    minSdk = 24
    targetSdk = 36
    val cliVersionCode = (project.findProperty("appVersionCode") as? String)?.toIntOrNull()
    val cliVersionName = (project.findProperty("appVersionName") as? String)?.takeIf { it.isNotBlank() }
    versionCode = cliVersionCode ?: 76
    versionName = cliVersionName ?: "2.5.4"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  splits {
    abi {
      isEnable = true
      reset()
      include("arm64-v8a", "armeabi-v7a")
      isUniversalApk = false
    }
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }

  androidResources {
    noCompress += "tflite"
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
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
      isMinifyEnabled = true
      isShrinkResources = true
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
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.browser)
  implementation(libs.androidx.documentfile)
  implementation(libs.androidx.security.crypto)
  implementation(libs.androidx.exifinterface)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.ui)
  implementation(libs.androidx.media3.transformer)
  implementation(libs.androidx.media3.effect)
  implementation(libs.androidx.media3.common)
  implementation(libs.coil.compose)
  implementation(libs.coil.video)
  implementation(libs.mlkit.text.recognition)
  implementation(libs.mlkit.barcode.scanning)
  implementation(libs.mlkit.objectDetection)
  implementation(libs.mlkit.image.labeling)
  implementation(libs.mlkit.face.detection)
  implementation(libs.mediapipe.tasks.vision)
  implementation(libs.mlkit.translate)
  implementation(libs.mlkit.language.id)
  implementation(libs.play.services.base)
  implementation(libs.play.services.mlkit.subject.segmentation)
  implementation(libs.kotlinx.serialization.json)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // implementation(libs.firebase.firestore)
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.zxing.core)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}

val downloadMobilenetV3EmbedderModel by tasks.registering {
  group = "build setup"
  description = "Downloads Google's official mobilenet_v3_small.tflite ImageEmbedder model into app/src/main/assets/ if missing."

  val modelUrl =
    "https://storage.googleapis.com/mediapipe-models/image_embedder/mobilenet_v3_small/float32/1/mobilenet_v3_small.tflite"
  val assetsDir = layout.projectDirectory.dir("src/main/assets").asFile
  val targetFile = File(assetsDir, "mobilenet_v3_small.tflite")

  outputs.file(targetFile)
  onlyIf { !targetFile.exists() || targetFile.length() < 100_000L }

  doLast {
    if (!assetsDir.exists() && !assetsDir.mkdirs()) {
      throw GradleException("Failed to create assets directory: ${assetsDir.absolutePath}")
    }
    val tempFile = File(assetsDir, "mobilenet_v3_small.tflite.tmp")
    logger.lifecycle("Downloading MediaPipe ImageEmbedder model from $modelUrl to ${targetFile.absolutePath}...")
    try {
      val connection = URI.create(modelUrl).toURL().openConnection() as HttpURLConnection
      connection.instanceFollowRedirects = true
      connection.connectTimeout = 30_000
      connection.readTimeout = 60_000
      val responseCode = connection.responseCode
      if (responseCode !in 200..299) {
        throw GradleException("Failed to download mobilenet_v3_small.tflite (HTTP $responseCode) from $modelUrl")
      }
      connection.inputStream.use { input ->
        tempFile.outputStream().use { output ->
          input.copyTo(output)
        }
      }
      if (!tempFile.exists() || tempFile.length() < 100_000L) {
        throw GradleException("Downloaded mobilenet_v3_small.tflite was missing or corrupted (${tempFile.length()} bytes).")
      }
      if (targetFile.exists()) {
        targetFile.delete()
      }
      if (!tempFile.renameTo(targetFile)) {
        tempFile.copyTo(targetFile, overwrite = true)
        tempFile.delete()
      }
      logger.lifecycle("Downloaded mobilenet_v3_small.tflite (${targetFile.length()} bytes).")
    } catch (e: Exception) {
      tempFile.delete()
      throw GradleException("Could not download mobilenet_v3_small.tflite: ${e.message}", e)
    }
  }
}

tasks.named("preBuild") {
  dependsOn(downloadMobilenetV3EmbedderModel)
}

tasks.matching {
  (it.name.startsWith("merge") || it.name.startsWith("generate")) && it.name.endsWith("Assets")
}.configureEach {
  dependsOn(downloadMobilenetV3EmbedderModel)
}

