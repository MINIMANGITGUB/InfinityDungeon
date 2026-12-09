plugins {
    id("net.fabricmc.fabric-loom") version "1.19.3"
    java
}

version = property("mod_version") as String
group = "idg"
base { archivesName = "infdungeon" }

repositories { mavenCentral() }

loom {
    splitEnvironmentSourceSets()
    mods {
        register("infdungeon") {
            sourceSet(sourceSets["main"])
            sourceSet(sourceSets["client"])
        }
    }
    // проверка в игре: gradlew runClient -Pshots=<папка>
    runs {
        named("client") {
            if (project.hasProperty("shots")) vmArg("-Didg.shots=" + project.property("shots"))
            if (project.hasProperty("walk")) {
                vmArg("-Didg.walk=true")
                vmArg("-Didg.autoplay=true")
            }
        }
    }
}

dependencies {
    minecraft("com.mojang:minecraft:${property("minecraft_version")}")
    implementation("net.fabricmc:fabric-loader:${property("loader_version")}")
    implementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")
}

java { toolchain.languageVersion = JavaLanguageVersion.of(25) }

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("fabric.mod.json") { expand("version" to project.version) }
}
