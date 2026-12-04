plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.applog.sample"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.applog.sample"
        minSdk = 23
        targetSdk = 35
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":sdk-okhttp"))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
