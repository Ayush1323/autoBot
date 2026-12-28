plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:models"))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}
