plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":automation:state-machine"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
