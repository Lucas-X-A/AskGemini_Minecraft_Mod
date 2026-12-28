plugins {
    id("dev.kikugie.stonecutter")
    id("net.fabricmc.fabric-loom") version "1.20.2" apply false
    id("net.fabricmc.fabric-loom-remap") version "1.20.2" apply false
    id("me.modmuss50.mod-publish-plugin") version "2.2.1" apply false
}

stonecutter active "26.4"

tasks.register("chiseledBuild") {
    group = "project"
    description = "Builds and collects mod JARs for all configured Minecraft versions."
    dependsOn(stonecutter.tasks.names("buildAndCollect").map { it.values })
}

tasks.register("chiseledClean") {
    group = "project"
    description = "Cleans build outputs across all configured Minecraft versions and the root build directory."
    dependsOn(stonecutter.tasks.names("clean").map { it.values })
    doLast {
        delete(layout.buildDirectory)
    }
}

tasks.register("chiseledPublishMods") {
    group = "publishing"
    description = "Publishes all configured Minecraft versions to Modrinth and CurseForge."
    dependsOn(stonecutter.tasks.names("publishMods").map { it.values })
}

tasks.register("chiseledPublishModrinth") {
    group = "publishing"
    description = "Publishes all configured Minecraft versions to Modrinth."
    dependsOn(stonecutter.tasks.names("publishModrinth").map { it.values })
}

tasks.register("chiseledPublishCurseforge") {
    group = "publishing"
    description = "Publishes all configured Minecraft versions to CurseForge."
    dependsOn(stonecutter.tasks.names("publishCurseforge").map { it.values })
}
