plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.hilt.android)
}

// Firebase solo se activa si el proyecto trae su google-services.json. Sin el archivo, CI y
// builds locales compilan igual y Firebase Auth degrada a "no disponible" en runtime.
// UI fixtures overwrite preferences and insert synthetic records. Keep them out of the
// normal development install. The isolated package does not use a Firebase project.
val isolatedUiTests = providers.gradleProperty("isolatedUiTests").orNull == "true"
if (file("google-services.json").exists() && !isolatedUiTests) {
    apply(plugin = "com.google.gms.google-services")
}

// Una release con cuentas no puede salir sin Firebase configurado: la app prometería registro,
// Pro y borrado in-app que no funcionarían. Debug/CI siguen compilando sin el archivo.
val releaseRequested = gradle.startParameter.taskNames.any { name ->
    name == "bundleRelease" || name == "assembleRelease" ||
        name.endsWith(":bundleRelease") || name.endsWith(":assembleRelease")
}
check(!releaseRequested || !isolatedUiTests) { "isolatedUiTests is for debug tests only" }
if (releaseRequested && !file("google-services.json").exists()) {
    throw GradleException(
        "Release con cuentas exige app/google-services.json (Firebase finai-501616). " +
            "No se commitea el archivo; cópialo solo en la máquina/CI de release."
    )
}

android {
    lint { lintConfig = rootProject.file("gradle/lint-google-http-client.xml") }

    sourceSets.getByName("androidTest").assets.directories += "../core/data/schemas"
    namespace = "com.gastos"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.gastos.ingresos"
        minSdk = 26
        targetSdk = 37
        versionCode = 58
        versionName = "1.9.26"

        // La app solo está traducida a español e inglés. Sin esta línea el bundle hereda los
        // idiomas que traen las librerías (pt, fr, ar, de, it, …) y Play intenta traducir
        // automáticamente las cadenas de la app a esos idiomas, falla y BLOQUEA la publicación
        // («Falló la traducción de estos idiomas»). Además el bundle pesa menos.
        androidResources.localeFilters += listOf("es", "en")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            // Leemos las credenciales SOLO desde variables de entorno del
            // proceso de build (o desde gradle.properties del home del
            // usuario). NUNCA hardcoded en el repositorio.
            val storeFilePath: String? = System.getenv("FINAI_KEYSTORE_FILE")
                ?: project.findProperty("finai.keystore.file") as String?
            storeFile = storeFilePath?.let { file(it) } ?: file("../finai-release.keystore")
            storePassword = System.getenv("FINAI_KEYSTORE_PASSWORD")
                ?: (project.findProperty("finai.keystore.password") as String? ?: "")
            keyAlias = System.getenv("FINAI_KEY_ALIAS")
                ?: (project.findProperty("finai.key.alias") as String? ?: "finai")
            keyPassword = System.getenv("FINAI_KEY_PASSWORD")
                ?: (project.findProperty("finai.key.password") as String? ?: "")
        }
    }

    buildTypes {
        debug {
            // Variante "FinAI Dev": paquete y datos aislados para probar
            // migraciones y nuevas funciones sin tocar la app estable.
            applicationIdSuffix = if (isolatedUiTests) ".uitest.dev" else ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
                "META-INF/DEPENDENCIES",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            )
        }
    }

    // Ambas traducciones deben estar disponibles al cambiar de idioma sin conexión.
    bundle {
        language { enableSplit = false }
    }

    splits {
        abi {
            isEnable = false
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
}

dependencies {
    constraints {
        implementation(libs.guava)
    }

    // Compose BOM
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)

    // Navigation
    implementation(libs.navigation.compose)

    // Room
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // El procesador de Hilt 2.61 incluye un lector anterior al formato de Kotlin 2.5.
    ksp(libs.kotlin.metadata.jvm)
    implementation(libs.hilt.navigation.compose.lib)

    // Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Coroutines
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)
    implementation(libs.play.review)
    implementation(libs.work.runtime.ktx)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)

    // Core modules
    implementation(project(":core:domain"))
    implementation(project(":core:data"))
    implementation(project(":core:common"))

    // Feature modules
    implementation(project(":feature:dashboard"))
    implementation(project(":feature:invoices"))
    implementation(project(":feature:incomes"))
    implementation(project(":feature:voice"))
    implementation(project(":feature:ai"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:backup"))
    implementation(project(":feature:chatbot"))

    // Atribución de instalación (Play Install Referrer): mide qué instalaciones vienen de finkit.eu
    implementation(libs.installreferrer)

    // País declarado por Play Billing (BillingConfig.countryCode) para el gate 2.0.
    implementation(libs.billing)

    // Testing
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.billing)
    androidTestImplementation(libs.play.services.auth)
    androidTestImplementation(libs.google.api.client.android)
    androidTestImplementation(libs.google.api.services.sheets)
    androidTestImplementation(libs.google.api.services.drive)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.room.testing)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
}
