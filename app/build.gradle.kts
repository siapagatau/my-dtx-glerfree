plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kendang.realpads"
    compileSdk = 34
    ndkVersion = "26.1.10909125"

    defaultConfig {
        // applicationId unik dari 3 varian lain (com.kendang.realpads, .free, .gler)
        // -> ini yang bikin APK FREE GLER ini bisa diinstall BERBARENGAN sama
        // ketiga varian lainnya di HP yang sama, karena Android nganggep semuanya
        // aplikasi yang beda (identitas install-nya dari applicationId, bukan dari
        // nama package Kotlin/namespace di atas).
        applicationId = "com.kendang.realpads.freegler"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0-free-gler"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    buildFeatures {
        compose = true
        prefab = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    buildTypes {
        release {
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
    packaging {
        resources.excludes.add("META-INF/*")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("com.google.oboe:oboe:1.9.3")
    // encoder PCM -> MP3 buat fitur record. Exclude com.android.support: TAndroidLame
    // masih narik support-compat lama yang isi class-nya bentrok (duplicate class)
    // sama androidx.core yang udah kita pakai di atas.
    implementation("com.github.naman14:TAndroidLame:1.1") {
        exclude(group = "com.android.support")
    }
}
