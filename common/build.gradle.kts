architectury {
    common(rootProject.property("enabled_platforms").toString().split(","))
}

base {
    archivesName.set("ideawork-common")
}

val fabricLoader = libs.fabric.loader
val architecturyApi = libs.architectury
val junitJupiter = libs.junit.jupiter
val junitPlatformLauncher = libs.junit.platform.launcher
val kotlinStdlib = libs.kotlin.stdlib

dependencies {
    add("modImplementation", fabricLoader)
    add("modApi", architecturyApi)

    add("testImplementation", junitJupiter)
    add("testRuntimeOnly", junitPlatformLauncher)
    add("testImplementation", kotlinStdlib)
}

tasks.test {
    useJUnitPlatform()
}
