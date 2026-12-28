import dev.kikugie.stonecutter.build.StonecutterBuildExtension
import me.modmuss50.mpp.ModPublishExtension
import me.modmuss50.mpp.ReleaseType
import net.fabricmc.loom.api.LoomGradleExtensionAPI
import org.gradle.api.plugins.BasePluginExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.jvm.tasks.Jar
import org.gradle.language.jvm.tasks.ProcessResources

val stonecutter = extensions.getByType<StonecutterBuildExtension>()
val mcVersion = stonecutter.current.version
val isUnobf = stonecutter.eval(mcVersion, ">=26.1")
val javaVersion = property("java_version").toString().toInt()
val modVersionBase = property("mod_version").toString()
val archivesBaseName = property("archives_base_name").toString()
val loaderVersion = property("loader_version").toString()
val minLoaderVersion = property("min_loader_version").toString()
val minecraftRange = property("minecraft_range").toString()
val publishMcVersions = property("publish_mc_versions").toString()
    .split(",")
    .map { it.trim() }
    .filter { it.isNotEmpty() }
val fabricApiVersion = property("fabric_api_version").toString()
val modrinthId = property("modrinth_id").toString()
val curseforgeId = property("curseforge_id").toString()

apply(plugin = if (isUnobf) "net.fabricmc.fabric-loom" else "net.fabricmc.fabric-loom-remap")
apply(plugin = "me.modmuss50.mod-publish-plugin")

version = "${modVersionBase}+${mcVersion}"
group = property("maven_group").toString()

extensions.configure<BasePluginExtension> {
    archivesName.set(archivesBaseName)
}

val sourceSets = extensions.getByType<SourceSetContainer>()

extensions.configure<LoomGradleExtensionAPI> {
    splitEnvironmentSourceSets()
    mods {
        create("askgemini") {
            sourceSet(sourceSets.getByName("main"))
            sourceSet(sourceSets.getByName("client"))
        }
    }
}

val loom = extensions.getByType<LoomGradleExtensionAPI>()

dependencies {
    add("minecraft", "com.mojang:minecraft:${mcVersion}")
    if (isUnobf) {
        add("implementation", "net.fabricmc:fabric-loader:${loaderVersion}")
        add("implementation", "net.fabricmc.fabric-api:fabric-api:${fabricApiVersion}")
    } else {
        add("mappings", loom.officialMojangMappings())
        add("modImplementation", "net.fabricmc:fabric-loader:${loaderVersion}")
        add("modImplementation", "net.fabricmc.fabric-api:fabric-api:${fabricApiVersion}")
    }
}

tasks.named<ProcessResources>("processResources") {
    val replaceProperties = mapOf(
        "version" to project.version.toString(),
        "min_loader_version" to minLoaderVersion,
        "minecraft_range" to minecraftRange,
        "java_version" to javaVersion.toString()
    )
    inputs.properties(replaceProperties)
    filesMatching("fabric.mod.json") {
        expand(replaceProperties)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(javaVersion)
    options.encoding = "UTF-8"
}

extensions.configure<JavaPluginExtension> {
    withSourcesJar()
    sourceCompatibility = JavaVersion.toVersion(javaVersion)
    targetCompatibility = JavaVersion.toVersion(javaVersion)
}

tasks.named<Jar>("jar") {
    val modVer = project.version.toString()
    val modName = rootProject.name

    inputs.property("archivesName", archivesBaseName)

    from(rootProject.file("LICENSE")) {
        rename { "${it}_${archivesBaseName}" }
    }

    manifest {
        attributes(
            mapOf(
                "Specification-Title" to "AskGemini",
                "Specification-Vendor" to "Luks_X_A",
                "Specification-Version" to modVer,
                "Implementation-Title" to modName,
                "Implementation-Version" to modVer,
                "Implementation-Vendor" to "Luks_X_A"
            )
        )
    }
}

val outputJarTask = tasks.named<Jar>(if (isUnobf) "jar" else "remapJar")

tasks.register<Copy>("buildAndCollect") {
    group = "build"
    description = "Builds and copies the ${mcVersion} mod JAR into the root build/libs directory."
    dependsOn(tasks.named("build"))
    from(outputJarTask)
    into(rootProject.layout.buildDirectory.dir("libs"))
}

extensions.configure<ModPublishExtension> {
    file.set(outputJarTask.flatMap { it.archiveFile })
    displayName.set("AskGemini ${modVersionBase} (MC ${publishMcVersions.joinToString("/")} - Fabric)")
    version.set(project.version.toString())
    type.set(ReleaseType.of(providers.environmentVariable("RELEASE_TYPE").orElse("stable").get()))
    changelog.set(
        providers.environmentVariable("RELEASE_CHANGELOG")
            .filter { it.isNotBlank() }
            .orElse(
                providers.fileContents(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
                    .asText
                    .orElse("No changelog provided.")
            )
    )
    modLoaders.add("fabric")

    // Safe by default: never uploads unless PUBLISH_DRY_RUN=false is explicitly set.
    dryRun.set(
        providers.environmentVariable("PUBLISH_DRY_RUN")
            .map { !it.equals("false", ignoreCase = true) }
            .orElse(true)
    )

    modrinth {
        projectId.set(modrinthId)
        accessToken.set(providers.environmentVariable("MODRINTH_TOKEN"))
        minecraftVersions.addAll(publishMcVersions)
        requires("fabric-api")
    }

    curseforge {
        projectId.set(curseforgeId)
        projectSlug.set("askgemini")
        accessToken.set(providers.environmentVariable("CURSEFORGE_TOKEN"))
        minecraftVersions.addAll(publishMcVersions)
        javaVersions.add(JavaVersion.toVersion(javaVersion))
        client.set(true)
        server.set(false)
        requires("fabric-api")
    }
}
