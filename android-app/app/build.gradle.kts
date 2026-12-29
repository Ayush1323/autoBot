plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.mindinventory.autobot"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.mindinventory.autobot"
        minSdk = 29
        targetSdk = 36
        versionCode = 15
        versionName = "0.5.9"
    }
    buildTypes {
        // Not debuggable, so Android optimizes the screen reading. Signed with the debug key for sideloading.
        release { signingConfig = signingConfigs.getByName("debug") }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = true
        }
    }
}

dependencies {
    implementation(project(":feature-dashboard"))
    implementation(project(":feature-session"))
    implementation(project(":automation:adapters"))
    implementation(project(":vision:detection"))
    implementation(project(":vision:classification"))
    implementation(libs.opencv.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.service)
    implementation(libs.core.ktx)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
}
