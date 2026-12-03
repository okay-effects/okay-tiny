plugins {
    `java-library`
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

repositories {
    mavenCentral()
}

// The check at compile time (RowsProcessor): annotationProcessor, javac's public API alone. It depends on nothing
// at all — it knows the library's classes by their names; the tests compile programs of the library with it
dependencies {
    testImplementation(project(":"))
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.compileJava {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

// JUnit's annotations are claimed by no processor (this one, on the test class path of JDK 21, claims none)
tasks.compileTestJava {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Werror"))
}

tasks.test {
    useJUnitPlatform()
    systemProperty("negative", file("src/test/negative").path)
    systemProperty("plain", file("src/test/plain").path)
    inputs.dir("src/test/plain")
    systemProperty("processor", sourceSets.main.get().output.asPath)
    systemProperty("library", rootProject.file("src/main/java/okay/tiny").path)
    inputs.dir("src/test/negative")
}

publishing {
    publications {
        create<MavenPublication>("okayTinyCheck") {
            artifactId = "okay-tiny-check"
            from(components["java"])
            pom {
                name = "okay-tiny-check"
                description = "The check of okay-tiny at compile time: an annotation processor that refuses a handler " +
                    "put with its type arguments written, so that a program with an unhandled effect does not compile."
                url = "https://github.com/okay-effects/okay-tiny"
                licenses {
                    license {
                        name = "Apache-2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                    }
                }
                developers {
                    developer {
                        id = "sergey-scherbina"
                        name = "Sergiy Shcherbyna"
                    }
                }
                scm {
                    url = "https://github.com/okay-effects/okay-tiny"
                    connection = "scm:git:https://github.com/okay-effects/okay-tiny.git"
                }
            }
        }
    }
    repositories {
        maven {
            name = "pages"
            url = uri(rootProject.layout.buildDirectory.dir("pages-maven"))
        }
    }
}
