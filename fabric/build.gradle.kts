plugins {
    alias(libs.plugins.shadow)
}

architectury {
    platformSetupLoomIde()
    fabric()
}

base {
    archivesName.set("ideawork-fabric")
}

val common: Configuration by configurations.creating
val shadowCommon: Configuration by configurations.creating
val developmentFabric: Configuration by configurations.getting

configurations.getByName("compileClasspath").extendsFrom(common)
configurations.getByName("runtimeClasspath").extendsFrom(common)
developmentFabric.extendsFrom(common)

// Loom 1.3 predates the Mixin build required by Fabric Loader 0.15.x on Java 17+.
// Keep the development runtime aligned with the Mixin shipped with the loader.
configurations.configureEach {
    resolutionStrategy.force("net.fabricmc:sponge-mixin:0.13.3+mixin.0.8.5")
}

val fabricLoader = libs.fabric.loader
val fabricApi = libs.fabric.api
val architecturyFabric = libs.architectury.fabric
val fabricLanguageKotlin = libs.fabric.language.kotlin

dependencies {
    add("modImplementation", fabricLoader)
    add("modApi", fabricApi)
    add("modApi", architecturyFabric)
    add("modImplementation", fabricLanguageKotlin)

    common(project(":common", "namedElements")) {
        isTransitive = false
    }
    shadowCommon(project(":common", "transformProductionFabric")) {
        isTransitive = false
    }
}

val modVersion = project.version
val minecraftVersionForResources = libs.versions.minecraft.get()
val fabricLoaderVersionForResources = libs.versions.fabricLoader.get()
val fabricApiVersionForResources = libs.versions.fabricApi.get()
val architecturyVersionForResources = libs.versions.architecturyApi.get()
val fabricKotlinVersionForResources = libs.versions.fabricLanguageKotlin.get()

tasks.processResources {
    inputs.property("version", modVersion)
    inputs.property("minecraft_version", minecraftVersionForResources)
    inputs.property("fabric_loader_version", fabricLoaderVersionForResources)
    inputs.property("fabric_api_version", fabricApiVersionForResources)
    inputs.property("architectury_version", architecturyVersionForResources)
    inputs.property("fabric_kotlin_version", fabricKotlinVersionForResources)

    filesMatching("fabric.mod.json") {
        expand(
            mapOf(
                "version" to modVersion,
                "minecraft_version" to minecraftVersionForResources,
                "fabric_loader_version" to fabricLoaderVersionForResources,
                "fabric_api_version" to fabricApiVersionForResources,
                "architectury_version" to architecturyVersionForResources,
                "fabric_kotlin_version" to fabricKotlinVersionForResources,
            ),
        )
    }
}

tasks.named<Jar>("jar") {
    archiveClassifier.set("dev")
}

tasks.shadowJar {
    exclude("architectury.common.json")
    configurations = listOf(shadowCommon)
    archiveClassifier.set("dev-shadow")
}

tasks.remapJar {
    injectAccessWidener.set(false)
    inputFile.set(tasks.shadowJar.get().archiveFile)
    dependsOn(tasks.shadowJar)
    archiveClassifier.set("")
}

tasks.named<Jar>("sourcesJar") {
    val commonSources = project(":common").tasks.named<Jar>("sourcesJar")
    dependsOn(commonSources)
    from(commonSources.map { zipTree(it.archiveFile) })
}
