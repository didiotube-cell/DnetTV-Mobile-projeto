plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "br.com.streamhub"
    compileSdk = 34

    defaultConfig {
        applicationId = "br.com.streamhub"
        minSdk = 23
        targetSdk = 34
        versionCode = 60
        versionName = "6.7"
    }

    // chave fixa: cada APK novo instala por cima do anterior
    signingConfigs {
        create("release") {
            storeFile = rootProject.file("streamhub.jks")
            storePassword = "streamhub123"
            keyAlias = "streamhub"
            keyPassword = "streamhub123"
        }
    }

    buildTypes {
        debug {
            // mesma chave do release: o APK do GitHub instala por cima do anterior (atualização)
            signingConfig = signingConfigs.getByName("release")
        }
        release {
            // protege o APK: ofusca e encolhe o código (regras em proguard-rules.pro)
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
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs = freeCompilerArgs + "-opt-in=androidx.media3.common.util.UnstableApi"
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("io.coil-kt:coil:2.6.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // transmitir para Chromecast / TV com Google Cast (versão celular)
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
}
