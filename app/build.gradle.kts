plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.morvehtv.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.morvehtv.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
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

dependencies {
    // Núcleo AndroidX (WindowInsetsControllerCompat, ViewCompat, isVisible…)
    implementation("androidx.core:core-ktx:1.15.0")
    // AppCompatActivity
    implementation("androidx.appcompat:appcompat:1.7.0")
    // OnBackPressedDispatcher + enableEdgeToEdge()
    implementation("androidx.activity:activity-ktx:1.9.3")
    // LinearProgressIndicator, MaterialButton y tema Material3
    implementation("com.google.android.material:material:1.12.0")
    // Inyección del arreglo antes de pintar la página + versión del WebView
    implementation("androidx.webkit:webkit:1.12.1")

    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test> {
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }
}
