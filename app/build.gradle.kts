import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    id("com.android.application")
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.koin.compiler)
}

val filoraxPreview = providers.gradleProperty("filoraxPreview").orNull == "true"
val filoraxArm64Preview = filoraxPreview && providers.gradleProperty("filoraxArm64Preview").orNull == "true"
val supportedFiloraxAbis = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
val filoraxAbi = providers.gradleProperty("filoraxAbi").orNull
require(filoraxAbi == null || filoraxAbi in supportedFiloraxAbis) {
    "Invalid -PfiloraxAbi value. Expected one of: ${supportedFiloraxAbis.joinToString()}"
}
require(!filoraxArm64Preview || filoraxAbi == null || filoraxAbi == "arm64-v8a") {
    "-PfiloraxArm64Preview=true cannot be combined with a non-arm64 -PfiloraxAbi value."
}
val selectedFiloraxAbi = filoraxAbi ?: "arm64-v8a".takeIf { filoraxArm64Preview }

val filoraxRtmpQa = providers.gradleProperty("filoraxRtmpQa").orNull == "true"
val stagedRtmp = layout.buildDirectory.file("rtmp-qa/rtmp-client.aar")
if (filoraxRtmpQa) {
    require(filoraxPreview) { "RTMP QA is only available in the separate FiloraX preview application." }
    val aar = stagedRtmp.get().asFile
    val checksum = aar.resolveSibling("${aar.name}.sha256")
    require(aar.isFile && checksum.isFile) { "Run tools/stage-rtmp-qa.sh first." }
    val actual = MessageDigest.getInstance("SHA-256").digest(aar.readBytes()).joinToString("") { "%02x".format(it) }
    require(actual == checksum.readText().trim()) { "Staged RTMP AAR checksum mismatch." }
}

android {
    namespace = "com.example.streamplayer"
    buildFeatures { compose = true; buildConfig = true }
    compileSdk {
        version = release(37) { minorApiLevel = 0 }
    }
    defaultConfig {
        buildConfigField("boolean", "RTMP_QA", filoraxRtmpQa.toString())
        applicationId = if (filoraxPreview) "com.filorax.player.v121test" else "com.filorax.player"
        manifestPlaceholders["filoraxLabel"] = when {
            filoraxRtmpQa -> "FiloraX RTMP QA"
            filoraxPreview -> "FiloraX Test 1.21"
            else -> "@string/app_name"
        }
        selectedFiloraxAbi?.let { abi -> ndk { abiFilters += abi } }
        minSdk = 24
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 28
        versionName = "1.24"
    }
    packaging {
        resources.excludes.addAll(setOf("META-INF/AL2.0", "META-INF/LGPL2.1"))
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug") // installable without own keystore
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":feature:player"))
    implementation(project(":feature:videopicker"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtimeCompose)
    implementation(project(":core:data"))
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:domain"))
    implementation(project(":core:media"))
    implementation(project(":core:ui"))
    implementation(project(":core:model"))
    implementation(libs.coil.compose)
    implementation(libs.koin.android)
    implementation(libs.koin.annotations)
    implementation(platform(libs.androidx.compose.bom))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-ripple")
    implementation(libs.androidx.compose.material3)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    val media3 = "1.11.1"
    if (filoraxRtmpQa) {
        implementation("androidx.media3:media3-datasource-rtmp:$media3") { exclude("io.antmedia", "rtmp-client") }
        implementation(files(stagedRtmp))
    }
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-inspector-frame:$media3")
}
