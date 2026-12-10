plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "com.gastos.data"
    compileSdk = 36

    defaultConfig {
        minSdk = 26

        val apiBaseUrl = providers.environmentVariable("FINAI_API_BASE_URL")
            .orElse("https://finai-ai-proxy.ymiydev.workers.dev")
            .get()
        buildConfigField(
            "String",
            "FINAI_API_BASE_URL",
            "\"" + apiBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    implementation(libs.androidx.core.ktx)
    implementation(libs.datastore.preferences)
    implementation(libs.installreferrer)
    implementation(libs.androidx.security.crypto)
    implementation(libs.work.runtime.ktx)
    implementation(libs.firebase.auth)
    implementation(libs.okhttp)

    api(project(":core:domain"))
    implementation(project(":core:common"))

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.mockwebserver)
    testImplementation("org.json:json:20240303")
}
