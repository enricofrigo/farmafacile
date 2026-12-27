plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "eu.frigo.farmafacile.integration.mlkit"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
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
    api(project(":core:scanner"))
    implementation(libs.google.mlkit.barcode.scanning)
    implementation(libs.google.mlkit.text.recognition)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}
