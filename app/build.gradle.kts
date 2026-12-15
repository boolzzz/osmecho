plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val signingKeys = listOf("OSMECHO_KEYSTORE_PATH", "OSMECHO_STORE_PASSWORD",
    "OSMECHO_KEY_ALIAS", "OSMECHO_KEY_PASSWORD")
val missingSigningKeys = signingKeys.filter { System.getenv(it).isNullOrBlank() }
val releaseStore = System.getenv("OSMECHO_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }?.let { file(it) }

fun validateReleaseCredentials() {
    if (missingSigningKeys.isNotEmpty()) {
        throw GradleException("Release 签名缺少环境变量 ${missingSigningKeys.joinToString()}")
    }
    if (releaseStore?.isFile != true) throw GradleException("OSMECHO_KEYSTORE_PATH 必须指向正式签名文件")
}

if (gradle.startParameter.taskNames.any { it.substringAfterLast(':') in setOf("assembleRelease", "bundleRelease") }) {
    validateReleaseCredentials()
}
// Also guard indirect invocations such as "assemble" or "build".
val checkReleaseSigning by tasks.registering {
    doLast { validateReleaseCredentials() }
}
tasks.matching { it.name in setOf("preReleaseBuild", "validateSigningRelease", "assembleRelease", "bundleRelease") }
    .configureEach { dependsOn(checkReleaseSigning) }

android {
    namespace = "com.boolzzz.osmecho"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.boolzzz.osmecho"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        ndk {
            abiFilters.addAll(setOf("arm64-v8a", "armeabi-v7a"))
        }
    }

    signingConfigs {
        create("release") {
            storeFile = releaseStore
            storePassword = System.getenv("OSMECHO_STORE_PASSWORD")
            keyAlias = System.getenv("OSMECHO_KEY_ALIAS")
            keyPassword = System.getenv("OSMECHO_KEY_PASSWORD")
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

val youtubedlAndroidVersion = "0.18.1"
val roomVersion = "2.6.1"
val media3Version = "1.4.1"

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.navigation:navigation-compose:2.8.4")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.browser:browser:1.8.0")

    // Room SQLite
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Media3 (ExoPlayer + Background MediaSession)
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")

    // Networking & JSON
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.9.0")

    // Image loading
    implementation("io.coil-kt:coil-compose:2.7.0")

    // On-device yt-dlp + ffmpeg
    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedlAndroidVersion")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$youtubedlAndroidVersion")
}
