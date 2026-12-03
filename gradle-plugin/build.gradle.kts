plugins {
    `java-gradle-plugin`
    `maven-publish`
}

group = "io.github.okay-effects"
version = rootProject.version

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
    withSourcesJar()
    withJavadocJar()
}

// what runs Gradle may be older than what the library needs: the plugin itself runs on 17
tasks.withType<JavaCompile>().configureEach {
    options.release = 17
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(gradleTestKit())
}

gradlePlugin {
    plugins {
        create("direct") {
            id = "io.github.okay-effects.direct"
            implementationClass = "okay.tiny.gradle.DirectPlugin"
            displayName = "okay-tiny direct style"
            description = "Compiles methods marked @Direct with the okay-tiny-direct javac plugin."
        }
    }
}

// the library's version, which the plugin adds to a build: said once, here
tasks.processResources {
    inputs.property("version", version)
    filesMatching("**/version.txt") { expand("version" to version) }
}

publishing {
    repositories {
        maven {
            name = "pages"
            url = uri(rootProject.layout.buildDirectory.dir("pages-maven"))
        }
    }
}

// A build of its own, made in a test: the plugin and the library from the repository this build writes
tasks.test {
    useJUnitPlatform()
    dependsOn(":publishAllPublicationsToPagesRepository", ":direct:publishAllPublicationsToPagesRepository",
        ":check:publishAllPublicationsToPagesRepository", "publishAllPublicationsToPagesRepository")
    systemProperty("repository", rootProject.layout.buildDirectory.dir("pages-maven").get().asFile.path)
    systemProperty("version", version)
}

// the plugin's own artifact, beside the library's (the marker, io.github.okay-effects.direct.gradle.plugin, names it)
publishing.publications.withType<MavenPublication>().matching { it.name == "pluginMaven" }.configureEach {
    artifactId = "okay-tiny-gradle-plugin"
}
