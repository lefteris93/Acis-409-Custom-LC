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
