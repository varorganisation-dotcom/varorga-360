plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "fr.varorganisation.booth360"
    compileSdk = 36

    defaultConfig {
        applicationId = "fr.varorganisation.booth360"
        minSdk = 29
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // Clé de signature fixe (fournie par GitHub Actions) pour pouvoir
    // mettre à jour l'appli sans la désinstaller (et sans perdre les vidéos).
    val ksPath = System.getenv("KEYSTORE_PATH")
    signingConfigs {
        if (ksPath != null) {
            create("varorga") {
                storeFile = file(ksPath)
                storeType = "pkcs12"
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "varorga360"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ksPath != null) signingConfig = signingConfigs.getByName("varorga")
        }
        debug {
            if (ksPath != null) signingConfig = signingConfigs.getByName("varorga")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // L'éditeur d'écrans est la même page que sur le PC (docs/editeur) : rangée dans l'appli pour marcher sans réseau
    sourceSets.getByName("main").assets.srcDir("../docs/editeur")

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.work:work-runtime-ktx:2.10.3")

    // 1.10+ : setSpeed() refait, corrige le blocage sur vidéo sans son (androidx/media#3006)
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-common:$media3")

    implementation("com.google.guava:guava:33.4.8-android")
    implementation("com.google.zxing:core:3.5.3")

    // Éditeur d'écrans : page web locale + détourage automatique (Google Play services)
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
}
