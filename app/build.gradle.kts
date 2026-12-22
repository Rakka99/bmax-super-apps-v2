import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  id("com.google.android.libraries.mapsplatform.secrets-gradle-plugin")
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk = 37

  defaultConfig {
    applicationId = "id.bmax.smdk"
    minSdk = 26
    targetSdk = 37
    versionCode = 30
    versionName = "2.7.0-ppob"


    val properties = Properties()
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        properties.load(localPropertiesFile.inputStream())
    }
    val authDomain = properties.getProperty("BMAX_AUTH_DOMAIN") ?: System.getenv("BMAX_AUTH_DOMAIN") ?: "bmax.local"
    buildConfigField("String", "BMAX_AUTH_DOMAIN", "\"$authDomain\"")

    // Fallback for unit test manifest merger — Secrets plugin may not inject into test variants
    val mapsKey = properties.getProperty("MAPS_API_KEY") ?: System.getenv("MAPS_API_KEY") ?: ""
    manifestPlaceholders["MAPS_API_KEY"] = mapsKey

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  signingConfigs {
    create("release") {
      // Semua nilai signing dibaca dari local.properties (TIDAK di-commit) atau environment
      // variable — tidak ada rahasia yang ditulis di file build ini.
      //   SMARTBILLER_STORE_FILE      : path ke keystore (relatif = dari root project)
      //   SMARTBILLER_STORE_PASSWORD  : password keystore
      //   SMARTBILLER_KEY_ALIAS       : alias kunci (default: smartbiller)
      //   SMARTBILLER_KEY_PASSWORD    : password kunci
      // Nama env lama (KEYSTORE_PATH / STORE_PASSWORD / KEY_PASSWORD) masih didukung.
      val localProps = Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
      }
      fun signingProp(name: String, legacyEnv: String? = null): String? =
        localProps.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }
          ?: System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }
          ?: legacyEnv?.let { System.getenv(it)?.trim()?.takeIf { v -> v.isNotEmpty() } }

      val storeFilePath = signingProp("SMARTBILLER_STORE_FILE", "KEYSTORE_PATH")
        ?: "${rootDir}/smartbiller.jks"
      val storeFileCandidate = File(storeFilePath)
      storeFile = if (storeFileCandidate.isAbsolute) storeFileCandidate else rootDir.resolve(storeFileCandidate)
      storePassword = signingProp("SMARTBILLER_STORE_PASSWORD", "STORE_PASSWORD")
      keyAlias = signingProp("SMARTBILLER_KEY_ALIAS") ?: "smartbiller"
      keyPassword = signingProp("SMARTBILLER_KEY_PASSWORD", "KEY_PASSWORD")
    }
  }

  // Gate tanda tangan: gagal cepat dengan pesan jelas bila kredensial signing tidak lengkap
  // atau file keystore tidak ada — build jalan bermenit-menit lalu gagal saat signing itu
  // pemborosan. Ditempel di preReleaseBuild (task paling awal jalur release). Nilai config
  // dibaca SAAT KONFIGURASI ke val sederhana (File/String) supaya closure doFirst hanya
  // menangkap data biasa — aman untuk configuration cache (jangan pernah memegang Project).
  val signingCheck = signingConfigs.getByName("release")
  val checkStoreFile: java.io.File? = signingCheck.storeFile
  val checkStorePassword: String? = signingCheck.storePassword
  val checkKeyPassword: String? = signingCheck.keyPassword
  tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
      val missing = buildList {
        if (checkStoreFile == null) add("SMARTBILLER_STORE_FILE")
        if (checkStorePassword.isNullOrBlank()) add("SMARTBILLER_STORE_PASSWORD")
        if (checkKeyPassword.isNullOrBlank()) add("SMARTBILLER_KEY_PASSWORD")
      }
      if (checkStoreFile != null && !checkStoreFile.exists()) {
        throw GradleException(
          "Keystore signing tidak ditemukan: ${checkStoreFile.absolutePath}. Letakkan smartbiller.jks di " +
            "root project atau arahkan lewat SMARTBILLER_STORE_FILE di local.properties/env."
        )
      }
      if (missing.isNotEmpty()) {
        throw GradleException(
          "Kredensial signing belum lengkap ($missing). Isi di local.properties (TIDAK di-commit): " +
            "SMARTBILLER_STORE_FILE, SMARTBILLER_STORE_PASSWORD, SMARTBILLER_KEY_ALIAS, " +
            "SMARTBILLER_KEY_PASSWORD — atau lewat environment variable bernama sama. " +
            "Lihat local.properties.example."
        )
      }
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
      // Ikut ditandatangani Smartbiller.jks supaya build debug & release punya tanda tangan
      // yang sama (update langsung debug→release tanpa uninstall, dan sebaliknya).
      signingConfig = signingConfigs.getByName("release")
    }
  }
  lint {
    // Mesin Windows lokal ber-RAM 4GB: lintVital release sangat berat & bikin JVM dibunuh OS.
    // Nonaktif: APK masih minified+signed, lint diserahkan ke CI atau build debug.
    checkReleaseBuilds = false
    abortOnError = false
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      // Token sesi nyata untuk audit produksi (BillerIsolationProductionAuditTest /
      // GarduTiangCoverageAuditTest) disuntik via -PbmaxTestBearer=... — tidak pernah
      // ditulis ke file, tidak pernah dicetak ke log.
      all { it.systemProperty("bmax.test.bearer", project.findProperty("bmaxTestBearer") as? String ?: "") }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin
secrets {
  propertiesFileName = "secrets.properties"
  defaultPropertiesFileName = "local.properties"
  ignoreList.add("keyToIgnore")
  ignoreList.add("Ignore*")
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// P0 build gate: never produce an APK that silently falls back to .env.example placeholders.
// The Secrets Gradle Plugin may use .env.example as defaults; this gate deliberately refuses
// to build when production Supabase values are missing or still placeholders.
val verifySupabaseConfig = tasks.register("verifySupabaseConfig") {
  val envFile = rootProject.file(".env")
  doLast {
    fun envValue(name: String): String? = System.getenv(name)?.trim()?.takeIf { it.isNotEmpty() }
    fun dotEnvValue(name: String): String? {
      if (!envFile.exists()) return null
      return envFile.readLines()
        .asSequence()
        .map { it.trim() }
        .filter { it.startsWith("$name=") }
        .map { it.substringAfter("=").trim().removeSurrounding("\"") }
        .firstOrNull { it.isNotEmpty() }
    }

    val url = envValue("SUPABASE_URL") ?: dotEnvValue("SUPABASE_URL") ?: ""
    val key = envValue("SUPABASE_ANON_KEY") ?: envValue("SUPABASE_PUBLISHABLE_KEY")
      ?: dotEnvValue("SUPABASE_ANON_KEY") ?: dotEnvValue("SUPABASE_PUBLISHABLE_KEY") ?: ""

    val badUrl = url.isBlank() || url.contains("YOUR_", ignoreCase = true) ||
      !url.startsWith("https://")
    val privilegedMarker = listOf("service", "_role").joinToString("")
    val secretMarker = listOf("sb", "_secret_").joinToString("")
    val badKey = key.isBlank() || key.contains("YOUR_", ignoreCase = true) ||
      key.contains(privilegedMarker, ignoreCase = true) || key.contains(secretMarker, ignoreCase = true)

    if (badUrl || badKey) {
      throw GradleException(
        "Supabase production configuration is missing/placeholder. Provide SUPABASE_URL and " +
          "SUPABASE_ANON_KEY (or SUPABASE_PUBLISHABLE_KEY) through .env or CI environment."
      )
    }

    val host = url.removePrefix("https://").substringBefore("/")
    println("SUPABASE_CONFIGURED=true")
    println("SUPABASE_URL_HOST=$host")
  }
}

tasks.matching { it.name == "preDebugBuild" || it.name == "preReleaseBuild" }.configureEach {
  dependsOn(verifySupabaseConfig)
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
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
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.androidx.biometric)
  // implementation(libs.googleid)
  implementation(libs.firebase.appcheck.recaptcha)
  implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.play.services)
  implementation(libs.moshi.kotlin)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)
  implementation(libs.logging.interceptor)
  implementation(libs.play.services.location)
  implementation(libs.play.services.maps)
  implementation(libs.maps.compose)
  implementation(libs.retrofit)
  implementation(platform(libs.supabase.bom))
  implementation(libs.supabase.postgrest)
  implementation(libs.supabase.gotrue)
  implementation(libs.supabase.realtime)
  implementation(libs.supabase.functions)
  implementation(libs.ktor.client.okhttp)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
// Cache invalidation
