plugins {
    id("com.android.application")
}

android {
    namespace = "com.videoplayer.legacy"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.videoplayer.legacy"
        minSdk = 1
        targetSdk = 19
        versionCode = 5
        versionName = "1.4.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
