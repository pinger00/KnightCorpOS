import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing lives outside the repository. Override the location with
// PREX_KEYSTORE_PROPERTIES; the file holds storeFile, storePassword, keyAlias, keyPassword.
val keystorePropertiesFile = file(
    System.getenv("PREX_KEYSTORE_PROPERTIES")
        ?: "${System.getProperty("user.home")}/Documents/KnightOS/.signing/keystore.properties"
)
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(keystorePropertiesFile.inputStream())
}

android {
    namespace = "com.castla.mirror"
    compileSdk = 35

    if (keystorePropertiesFile.exists()) {
        signingConfigs {
            create("release") {
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    defaultConfig {
        applicationId = "fyi.knightcorp.movil"   // El modo «solo móvil»: otra app, al lado de KnightCorp OS
        // La que se prueba desde la Forja: otra app, con sus propios ajustes, al lado de la buena
        val prueba = providers.gradleProperty("KNIGHTOS_PRUEBA").isPresent
        if (prueba) applicationIdSuffix = ".prueba"
        manifestPlaceholders["nombre"] = if (prueba) "PRUEBA · KnightCorp Móvil" else "KnightCorp Móvil"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("PREX_VERSION_CODE").get().toInt()
        versionName = providers.gradleProperty("PREX_VERSION_NAME").get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Cloudflared ya solo va en arm64; Vosk traía también x86/armv7 (+27 MB) que ningún móvil nuestro usa.
        // -PEMULADOR=ruta.aar: solo para probar la voz en el emulador, que es x86_64.
        ndk { abiFilters += if (project.hasProperty("EMULADOR")) "x86_64" else "arm64-v8a" }
    }

    buildTypes {
        debug {
            // Side-by-side with the release build; never handed out.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.8"
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        // cloudflared must exist as a real file in nativeLibraryDir: Android 10+ only lets an
        // app execute binaries from there.
        jniLibs.useLegacyPackaging = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // NanoHTTPD (HTTP + WebSocket server)
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("org.nanohttpd:nanohttpd-websocket:2.3.1")

    // Shizuku
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // AndroidX Core
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-service:2.7.0")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // QR Code generation
    implementation("com.google.zxing:core:3.5.2")

    // «prepara auto» sin conexión, reconocimiento de voz en el móvil (Apache-2.0). El modelo va en
    // assets/vosk-es (fuera de git: herramientas/bajar-vosk.sh).
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")

    // La voz incluida (Apache-2.0; solo arm64). La 1.x lleva dentro el paso a fonemas; la 2.x lo quitó.
    implementation(files(findProperty("EMULADOR") ?: "libs/sherpa-onnx-1.13.8.aar"))

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("io.mockk:mockk:1.13.9")
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
    testImplementation("androidx.test.ext:junit:1.1.5")

    // Android Instrumented Tests (스크린샷 자동화용)
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test:rules:1.5.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

// (paso A del modo sin conexión): copia del voicebox del servidor dentro de la app, para cargarlo sin red. Se
// toma del servidor en cada compilación, así que va siempre a la par con lo que sirve PREX. La biblioteca de
// música (static/music, ~210 MB) no: la copia la app por Wi‑Fi (MusicaLocal).
val voiceboxServidor = file("../../server/app")
val voiceboxGenerado = layout.buildDirectory.dir("generated/voicebox")
val copiarVoicebox by tasks.registering(Sync::class) {
    into(voiceboxGenerado.map { it.dir("voicebox") })
    from(voiceboxServidor.resolve("templates")) {
        include("index.html")   // Tal cual: las variables las rellena la app (movil/Plantilla.kt)
    }
    from(voiceboxServidor.resolve("static")) {
        into("static")
        include("style.css", "integration.js", "prex-retry.js", "realtime.js", "script.js", "startup.js",
            "voicebox-prex.js", "idioma-en.js", "favicon.ico", "prex2024.jpg", "wallpaper-ligero.webp", "private/silenton.mp3",
            "salpicadero/**", "audio/**")
    }
    from(voiceboxServidor.resolve("audio")) {
        into("audio")
        include("*.wav", "*.mp3")
    }
}
android.sourceSets["main"].assets.srcDir(voiceboxGenerado)
tasks.named("preBuild") { dependsOn(copiarVoicebox) }
