plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.jetbrains.kotlin.android)
}

android {
    namespace = "com.motogeek.telemetry.car"
    compileSdk = 35

    defaultConfig {
        minSdk = 29
    }

    buildFeatures {
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    // Shared Car App Library core only; :app adds app-projected and a future :automotive module adds app-automotive.
    implementation(libs.androidx.car.app)
    implementation(libs.maplibre.android.sdk)

    testImplementation(libs.junit)
}
