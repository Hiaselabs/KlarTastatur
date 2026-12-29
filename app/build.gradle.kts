plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Die Build-Nummer von GitHub Actions wird zur Version, damit jedes Release ein Update ist.
val runNo = System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: 0

android {
    namespace = "io.github.hiaselabs.tastatur"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.hiaselabs.tastatur"
        minSdk = 29
        targetSdk = 34
        versionCode = 200 + runNo
        versionName = "1.1.$runNo"

        // GIF-Dienst KLIPY: Schlüssel der App aus dem Repository-Secret KLIPY_KEY. Ohne ihn nimmt die App
        // Wikimedia Commons (offen, ohne Schlüssel). In der fertigen APK ist er wie bei jeder App auslesbar.
        val klipy = System.getenv("KLIPY_KEY").orEmpty().filter { it.isLetterOrDigit() || it in "-_" }
        buildConfigField("String", "KLIPY_KEY", "\"$klipy\"")

        // Offline-Spracherkennung (whisper.cpp) für 64-Bit-ARM – das sind praktisch alle aktuellen Handys
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static") }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Nur vorläufig mit dem örtlichen Debug-Schlüssel des Rechners. Der Workflow signiert die fertige APK
            // mit dem eigenen Schlüssel, der nie im Repo liegt (siehe apk.yml).
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    testOptions {
        unitTests {
            // Für die Bild-Tests (Tastatur wird ohne Handy gerendert)
            isIncludeAndroidResources = true
            all { it.maxHeapSize = "2g" }
        }
    }
}

dependencies {
    // Aussehen der Autofill-Vorschläge in der Leiste (Passwörter, Adressen, Karten – ab Android 11)
    implementation("androidx.autofill:autofill:1.1.0")
    // Codes aus SMS mit Zustimmungsfenster von Android, ohne SMS-Berechtigung
    implementation("com.google.android.gms:play-services-auth-api-phone:18.2.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// Bei fehlgeschlagenen Tests die ganze Meldung im Build-Log zeigen
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
