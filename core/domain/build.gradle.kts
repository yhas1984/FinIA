plugins {
    alias(libs.plugins.kotlin.serialization)
    id("com.android.library")
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "com.gastos.domain"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

dependencies {
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    implementation(libs.coroutines.core)

    // Hilt para los @Inject constructor de los UseCases
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}
