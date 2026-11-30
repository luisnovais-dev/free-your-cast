plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.freeyourcast"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.freeyourcast"
        // 29: a criação de grupo com frequência explícita (WifiP2pConfig.Builder)
        // exige API 29. Abaixo disso não há caminho de SCC, então não suportamos.
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // Sem ofuscação por enquanto: o APK precisa ser auditável linha a linha.
            // O projeto existe justamente para quem quiser verificar o que roda no aparelho.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = false
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // PreferenceFragmentCompat + SwitchPreferenceCompat para a tela de configuração.
    implementation("androidx.preference:preference:1.2.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Cliente ADB sobre TCP para o próprio adbd da TV (127.0.0.1:5555), usado só na tela de receptores concorrentes.
    implementation("dev.mobile:dadb:1.2.10")
    testImplementation("junit:junit:4.13.2")
    // Robolectric: roda o WifiP2pConfig.Builder real na JVM (testes do caminho do grupo).
    testImplementation("org.robolectric:robolectric:4.18.1")
}
