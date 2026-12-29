pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven {
            url = uri("https://salesforce-marketingcloud.github.io/MarketingCloudSDK-Android/repository")
            content { includeGroupByRegex("com[.]salesforce[.]marketingcloud.*") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "InboxReference"
include(":app")
