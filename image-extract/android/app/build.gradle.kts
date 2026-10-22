plugins {
    id("com.android.application")
}

android {
    namespace = "com.fj.imgextract"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.fj.imgextract"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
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

    packaging {
        resources.excludes += setOf("META-INF/*")
    }

    // 不需要 Kotlin/Compose, 纯 Java + 平台控件
    buildFeatures {
        buildConfig = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // 零第三方依赖: 只用 Android 平台 API
}