plugins {
    alias(libs.plugins.shadow)
}

architectury {
    platformSetupLoomIde()
    forge()
}

base {
    archivesName.set("ideawork-forge")
}

val common: Configuration by configurations.creating
val shadowCommon: Configuration by configurations.creating
val developmentForge: Configuration by configurations.getting

configurations.getByName("compileClasspath").extendsFrom(common)
configurations.getByName("runtimeClasspath").extendsFrom(common)
developmentForge.extendsFrom(common)

val forgeVersion = libs.versions.forge.get()
val architecturyForge = libs.architectury.forge
val kotlinForForge = libs.kotlinforforge

dependencies {
    add("forge", "net.minecraftforge:forge:$forgeVersion")
    add("modApi", architecturyForge)
    add("implementation", kotlinForForge)

    common(project(":common", "namedElements")) {
        isTransitive = false
    }
    shadowCommon(project(":common", "transformProductionForge")) {
        isTransitive = false
    }
}

val modVersion = project.version
val minecraftVersionForResources = libs.versions.minecraft.get()
val forgeVersionForResources = libs.versions.forge.get()
val architecturyVersionForResources = libs.versions.architecturyApi.get()
val kotlinForForgeVersionForResources = libs.versions.kotlinForForge.get()

tasks.processResources {
    inputs.property("version", modVersion)
    inputs.property("minecraft_version", minecraftVersionForResources)
    inputs.property("forge_version", forgeVersionForResources)
    inputs.property("architectury_version", architecturyVersionForResources)
    inputs.property("kotlin_for_forge_version", kotlinForForgeVersionForResources)

    filesMatching("META-INF/mods.toml") {
        expand(
            mapOf(
                "version" to modVersion,
                "minecraft_version" to minecraftVersionForResources,
                "forge_version" to forgeVersionForResources,
                "architectury_version" to architecturyVersionForResources,
                "kotlin_for_forge_version" to kotlinForForgeVersionForResources,
            ),
        )
    }
}

tasks.named<Jar>("jar") {
    archiveClassifier.set("dev")
}

tasks.shadowJar {
    exclude("fabric.mod.json")
    exclude("architectury.common.json")
    configurations = listOf(shadowCommon)
    archiveClassifier.set("dev-shadow")
}

tasks.remapJar {
    inputFile.set(tasks.shadowJar.get().archiveFile)
    dependsOn(tasks.shadowJar)
    archiveClassifier.set("")
}

tasks.named<Jar>("sourcesJar") {
    val commonSources = project(":common").tasks.named<Jar>("sourcesJar")
    dependsOn(commonSources)
    from(commonSources.map { zipTree(it.archiveFile) })
}
