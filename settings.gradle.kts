pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://artifactory-external.vkpartner.ru/artifactory/maven")
            // SEC-12: сторонний репозиторий отдаёт только артефакты RuStore SDK,
            // а не любые группы (защита от dependency confusion).
            content { includeGroupByRegex("ru\\.rustore\\.sdk.*") }
        }
    }
}

rootProject.name = "SlideShow"
include(":app")
