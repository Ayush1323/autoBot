plugins {
    alias(libs.plugins.android.library)

}

android {
    namespace = "com.mindinventory.autobot.data.repositories"
    compileSdk = 36
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

dependencies {
    api(project(":data:database"))
    api(project(":automation:state-machine"))
    testImplementation(libs.coroutines.test)
    testImplementation(libs.junit)
}
