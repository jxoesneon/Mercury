plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.mercury.launcher"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.mercury.launcher"
        minSdk = 29
        targetSdk = 35
        versionCode = 1000
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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
        compose = true
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":core:index"))
    implementation(project(":core:physics"))
    implementation(project(":core:search"))
    implementation(project(":core:notifications"))
    implementation(project(":core:wellbeing"))
    implementation(project(":core:iconpack"))
    implementation(project(":core:profiles"))
    implementation(project(":core:backup"))
    implementation(project(":plugin-sdk"))
    implementation(project(":platform:android"))
    implementation(project(":ui"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.window)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
}
