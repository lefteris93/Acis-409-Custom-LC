plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "gr.worklog.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "gr.worklog.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
    }

    // A fixed signing key so every build (local or CI) is signed identically,
    // which lets a new APK install over an older one instead of failing with
    // "App not installed". This is only a debug/personal key, not a Play key.
    signingConfigs {
        create("shared") {
            storeFile = file("worklog.keystore")
            storePassword = "worklog123"
            keyAlias = "worklog"
            keyPassword = "worklog123"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// The web app is the single source of truth: copy it into assets on every build.
val copyWebApp = tasks.register<Copy>("copyWebApp") {
    from("../../index.html")
    into("src/main/assets")
}
tasks.named("preBuild") {
    dependsOn(copyWebApp)
}
