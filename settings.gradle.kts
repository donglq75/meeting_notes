pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // MSAL's Android common dependency resolves Microsoft-maintained artifacts here.
        maven { url = uri("https://pkgs.dev.azure.com/identitydivision/identity-maven/_packaging/identity/maven/v1") }
    }
}
rootProject.name = "MeetingNote"
include(":app")
