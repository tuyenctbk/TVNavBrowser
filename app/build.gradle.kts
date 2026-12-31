import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.kapt)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
}

val localProperties = Properties().apply {
    val propsFile = rootProject.file("local.properties")
    if (propsFile.exists()) {
        propsFile.inputStream().use { load(it) }
    }
}

fun localSecret(key: String): String? =
    localProperties.getProperty(key)?.takeIf { it.isNotBlank() }
        ?: System.getenv(key)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.tdpham.navitvbrowser"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tdpham.navitvbrowser"
        minSdk = 24
        targetSdk = 36
        versionCode = 54
        versionName = "3.10.2"


        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore").takeIf { it.exists() }
                ?: file("${System.getProperty("user.home")}/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            val storeFilePath = localSecret("RELEASE_STORE_FILE") ?: "common_release_key.jks"
            val candidateStore = rootProject.file(storeFilePath)
            if (candidateStore.exists()) {
                storeFile = candidateStore
            }
            storePassword = localSecret("RELEASE_STORE_PASSWORD")
            keyAlias = localSecret("RELEASE_KEY_ALIAS")
            keyPassword = localSecret("RELEASE_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.android.billing.ktx)
    implementation(libs.play.app.update)
    implementation(libs.play.app.update.ktx)
    // Core Android
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.kotlin.stdlib)

    // Lifecycle & ViewModel
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    // Room Database
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    kapt(libs.androidx.room.compiler)

    // Firebase (using BOM for version management)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.crashlytics)
    // implementation(libs.firebase.messaging)
    implementation(libs.firebase.remoteconfig)
    implementation(libs.firebase.firestore)

    // Google Mobile Ads (AdMob) — disabled to keep browser 100% ad-free & lightweight
    // implementation(libs.google.admob)

    // WebView AndroidX support
    implementation(libs.androidx.webkit)

    // Gemini AI via Firebase Vertex AI
    implementation(libs.firebase.vertexai)
    // implementation(libs.okhttp)

    // Android TV Leanback
    implementation(libs.androidx.leanback)

    // Google Play In-App Review
    implementation(libs.play.review)

    // QR code generation
    implementation(libs.zxing.core)

    // Testing
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}