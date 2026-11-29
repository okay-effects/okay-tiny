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

// OPTIONAL: an annotation processor that only generates source (docs/sugar.md). An effect is written as ever; marked
// @Effect, its operations are functions beside it, and its port a plain interface. The library knows nothing of
// this module, a program that uses none of it loses nothing, and nothing of it is there at run time:
// compileOnly + annotationProcessor (javac runs no processor it is not told of, since JDK 23)
dependencies {
    api(project(":"))
    testAnnotationProcessor(sourceSets.main.get().output)
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.compileJava {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

// JUnit's annotations are claimed by no processor, which -Xlint:processing tells of: javac's, for any processor.
// That what is generated compiles under -Xlint:all -Werror is RefusedTest.whatIsGeneratedCompilesUnderTheStrictest
tasks.compileTestJava {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Werror"))
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("okayTinySugar") {
            artifactId = "okay-tiny-sugar"
            from(components["java"])
            pom {
                name = "okay-tiny-sugar"
                description = "Optional sugar for okay-tiny: an annotation processor that generates, for an effect " +
                    "marked @Effect, a function for each operation and its port as a plain interface."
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
