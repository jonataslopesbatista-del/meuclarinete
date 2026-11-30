plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "br.com.meuclarinete"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.com.meuclarinete"
        minSdk = 23
        targetSdk = 32
        versionCode = 1
        versionName = "1.0"
    }
}
