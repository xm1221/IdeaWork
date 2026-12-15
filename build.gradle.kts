import net.fabricmc.loom.api.LoomGradleExtensionAPI
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.tasks.GenerateModuleMetadata
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.javadoc.Javadoc
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.architectury.plugin)
    alias(libs.plugins.architectury.loom) apply false
    alias(libs.plugins.shadow) apply false
}

architectury {
    minecraft = libs.versions.minecraft.get()
}

val minecraftVersion = libs.versions.minecraft.get()
val modBaseVersion = rootProject.property("mod_version").toString()
val isReleaseBuild = System.getenv("RELEASE") == "true"
val resolvedModVersion = if (isReleaseBuild) {
    "$modBaseVersion+$minecraftVersion"
} else {
    "$modBaseVersion+$minecraftVersion-SNAPSHOT"
}
val kotlinStdlib = libs.kotlin.stdlib

allprojects {
    group = rootProject.property("maven_group").toString()
    version = resolvedModVersion

    apply(plugin = "java")
    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "architectury-plugin")

    repositories {
        maven("https://maven.fabricmc.net/")
        maven("https://maven.architectury.dev/")
        maven("https://maven.minecraftforge.net/")
        maven("https://thedarkcolour.github.io/KotlinForForge/")
        mavenCentral()
    }

    dependencies {
        add("compileOnly", kotlinStdlib)
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(17)
    }

    tasks.withType<KotlinCompile>().configureEach {
        kotlinOptions {
            jvmTarget = "17"
        }
    }

    tasks.withType<Javadoc>().configureEach {
        options.encoding = "UTF-8"
        (options as? StandardJavadocDocletOptions)?.apply {
            charSet = "UTF-8"
            docEncoding = "UTF-8"
            addStringOption("Xdoclint:none", "-quiet")
        }
    }

    tasks.withType<GenerateModuleMetadata>().configureEach {
        enabled = false
    }

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(17))
        }
        withSourcesJar()
        withJavadocJar()
    }
}

subprojects {
    apply(plugin = "dev.architectury.loom")
    apply(plugin = "maven-publish")
    val loom = extensions.getByName<LoomGradleExtensionAPI>("loom")

    dependencies {
        add("minecraft", "com.mojang:minecraft:$minecraftVersion")
        add("mappings", loom.officialMojangMappings())
    }

    extensions.configure<PublishingExtension> {
        repositories {
            val repoDir = (findProperty("mavenRepo") as String?)?.takeIf { it.isNotBlank() }
                ?: System.getenv("MAVEN_REPO")?.takeIf { it.isNotBlank() }
            if (repoDir != null) {
                maven {
                    name = "xm1221Maven"
                    url = uri(repoDir)
                }
            }
        }

        publications {
            register<MavenPublication>("maven") {
                artifactId = "ideawork-${project.name}"

                val javaComponent = components.findByName("java")
                if (javaComponent != null) {
                    from(javaComponent)
                } else {
                    project.afterEvaluate {
                        from(components["java"])
                    }
                }

                pom {
                    name.set("IdeaWork (${project.name})")
                    description.set(
                        "Cross-loader Minecraft 1.20.1 library for runtime dimensions, " +
                            "staged world generation, and timeline-driven genesis VFX.",
                    )
                    url.set("https://github.com/xm1221/IdeaWork")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://opensource.org/licenses/MIT")
                        }
                    }
                    developers {
                        developer {
                            id.set("xm1221")
                            name.set("xm1221")
                        }
                    }
                    scm {
                        connection.set("scm:git:https://github.com/xm1221/IdeaWork.git")
                        developerConnection.set("scm:git:ssh://git@github.com/xm1221/IdeaWork.git")
                        url.set("https://github.com/xm1221/IdeaWork")
                    }
                }
            }
        }
    }
}

tasks.register("publishMaven") {
    dependsOn(":common:publish", ":fabric:publish", ":forge:publish")
}
