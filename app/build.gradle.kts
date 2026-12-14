plugins {
    id("com.android.application")
    kotlin("plugin.serialization")
    kotlin("plugin.compose")
}

android {
    namespace = "com.camperhub.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.camperhub.app"
        minSdk = 31
        targetSdk = 37
        versionCode = 5
        versionName = "1.1.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    packaging {
        resources.excludes += "META-INF/INDEX.LIST"
        resources.merges += "META-INF/io.netty.versions.properties"
        resources.pickFirsts += "META-INF/license/**"
        resources.pickFirsts += "META-INF/native-image/io.netty/netty-codec-native-quic/**"
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11
    }
}

dependencies {
    // Android
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.car.app:app:1.8.0-rc01")
    implementation("androidx.car.app:app-projected:1.8.0-rc01")

    // Compose (for future UI development)
    implementation("androidx.compose.ui:ui:1.13.1")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.ui:ui-tooling-preview:1.13.1")
    debugImplementation("androidx.compose.ui:ui-tooling:1.13.1")

    // Ktor (embedded web server)
    implementation("io.ktor:ktor-server-core:3.6.2")
    implementation("io.ktor:ktor-server-netty:3.6.2")
    implementation("io.ktor:ktor-server-websockets:3.6.2")
    implementation("io.ktor:ktor-server-cors:3.6.2")
    implementation("io.ktor:ktor-server-default-headers:3.6.2")

    // Local discovery and QR codes
    implementation("org.jmdns:jmdns:3.6.5")
    implementation("com.google.zxing:core:3.5.4")

    // Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.2")

    // Logging
    implementation("io.github.oshai:kotlin-logging:8.0.7")

    // Testing
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
}
