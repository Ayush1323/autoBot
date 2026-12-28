plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:models"))
    compileOnly(libs.opencv.host)
    testImplementation(libs.opencv.host)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test { maxParallelForks = 2 }
