plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation(project(":automation:adapters"))
    testImplementation(project(":vision:detection"))
    testImplementation(project(":vision:classification"))
    testImplementation(libs.opencv.host)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

tasks.test { maxParallelForks = 2 }
