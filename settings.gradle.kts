pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository {
                ivy {
                    name = "SudachiDictReleases"
                    url = uri("https://github.com/WorksApplications/SudachiDict/releases/download")
                    patternLayout {
                        artifact("v[revision]/[artifact]-[revision]-[classifier].[ext]")
                    }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("com.worksap.nlp", "sudachi-dictionary") }
        }
    }
}

rootProject.name = "word-cameo"
