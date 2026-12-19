plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.abdul.offercheck"
    compileSdk = 34
    // Optional fixed release key, supplied by CI as a secret. Without it the default debug key is used.
    val ksPassword = System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotEmpty() }
    defaultConfig {
        applicationId = "com.abdul.offercheck"
        minSdk = 26
        targetSdk = 34
        // The run number only goes up, so every new build counts as an update. The offset keeps it above older installs.
        versionCode = 1000 + (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0"
    }
    if (ksPassword != null) {
        signingConfigs.create("fixed") {
            storeFile = file("offercheck.keystore")
            storeType = "pkcs12"
            storePassword = ksPassword
            keyAlias = "offercheck"
            keyPassword = ksPassword
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("fixed")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
