plugins { id("com.android.application") }

val releaseKeystorePath = System.getenv("THORVAULT_KEYSTORE_PATH")
val releaseKeystorePassword = System.getenv("THORVAULT_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("THORVAULT_KEY_ALIAS")
val releaseKeyPassword = System.getenv("THORVAULT_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseKeystorePath, releaseKeystorePassword, releaseKeyAlias, releaseKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "uk.snetwork.thorvault"
    compileSdk = 36
    defaultConfig {
        applicationId = "uk.snetwork.thorvault"
        minSdk = 26
        targetSdk = 36
        versionCode = 1231
        versionName = "0.12.31-alpha"
    }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }
    buildTypes {
        getByName("debug") {
            // Keep development builds separate from the permanent ThorVault app.
            // This prevents an ephemeral runner debug key from blocking signed updates.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        getByName("release") {
            isMinifyEnabled = false
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.webkit:webkit:1.16.0")
    implementation("androidx.work:work-runtime:2.11.2")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.core:core:1.16.0")
}
