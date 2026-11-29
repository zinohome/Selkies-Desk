import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseSigning = listOf(
    "SELKIES_ANDROID_KEYSTORE",
    "SELKIES_ANDROID_STORE_PASSWORD",
    "SELKIES_ANDROID_KEY_ALIAS",
    "SELKIES_ANDROID_KEY_PASSWORD"
).map { providers.environmentVariable(it).orNull?.takeIf(String::isNotBlank) }

val signingProperties = Properties()
val signingPropertiesFile = rootProject.file("keys/keystore.properties")
if (signingPropertiesFile.exists()) {
    signingPropertiesFile.inputStream().use { signingProperties.load(it) }
}

android {
    namespace = "io.github.zinohome.selkiesdesk"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.zinohome.selkiesdesk"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "0.4.2"
    }

    if (releaseSigning.any { it != null }) {
        val (keystore, storeSecret, alias, keySecret) = releaseSigning
        require(keystore != null && storeSecret != null && alias != null && keySecret != null) {
            "All four SELKIES_ANDROID_* release signing variables must be set together."
        }
        val distribution = signingConfigs.create("distribution") {
            storeFile = file(keystore)
            storePassword = storeSecret
            keyAlias = alias
            keyPassword = keySecret
        }
        buildTypes.named("release") {
            signingConfig = distribution
        }
    } else if (signingProperties.isNotEmpty()) {
        val distribution = signingConfigs.create("distribution") {
            storeFile = rootProject.file(signingProperties.getProperty("storeFile"))
            storePassword = signingProperties.getProperty("storePassword")
            keyAlias = signingProperties.getProperty("keyAlias")
            keyPassword = signingProperties.getProperty("keyPassword")
        }
        buildTypes.named("release") {
            signingConfig = distribution
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.webkit:webkit:1.13.0")
    testImplementation("junit:junit:4.13.2")
}
