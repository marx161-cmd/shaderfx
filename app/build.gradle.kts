plugins {
    id("com.android.application")
}

android {
    namespace = "dev.marx.shaderfx"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.marx.shaderfx"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // Legacy Xposed API (same jar as the four modules this one replaces).
    compileOnly(files("libs/api-82.jar"))
    testImplementation("junit:junit:4.13.2")
}
