pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "autobot"
include(
    ":app",
    ":core:models", ":core:engine", ":core:rules",
    ":vision:detection", ":vision:classification",
    ":automation:adapters", ":automation:state-machine",
    ":data:database", ":data:repositories",
    ":feature-dashboard", ":feature-session",
    ":tests",
)
