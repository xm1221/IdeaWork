pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/")
        maven("https://maven.architectury.dev/")
        maven("https://maven.minecraftforge.net/")
        maven("https://thedarkcolour.github.io/KotlinForForge/")
        gradlePluginPortal()
    }
}

rootProject.name = "ideawork"

include("common")
include("fabric")
include("forge")
