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

// the Spring Boot it is built and tested with: the default, or -PspringBoot=4.2.0. CI runs both lines
val springBoot = (findProperty("springBoot") ?: "3.5.16").toString()

// Spring, SLF4J and Micrometer are the application's: compiled against, never brought. The artifact depends on
// okay-tiny alone.
dependencies {
    api(project(":"))
    compileOnly(platform("org.springframework.boot:spring-boot-dependencies:$springBoot"))
    compileOnly("org.springframework:spring-tx")
    compileOnly("org.springframework.boot:spring-boot-autoconfigure")
    compileOnly("org.slf4j:slf4j-api")
    compileOnly("io.micrometer:micrometer-core")
    testImplementation(platform("org.springframework.boot:spring-boot-dependencies:$springBoot"))
    testImplementation("org.springframework.boot:spring-boot-starter-jdbc")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("io.micrometer:micrometer-core")
    testRuntimeOnly("com.h2database:h2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Xlint:-processing", "-Werror"))
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:none", "-quiet")
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("okayTinySpring") {
            artifactId = "okay-tiny-spring"
            from(components["java"])
            pom {
                name = "okay-tiny-spring"
                description = "okay-tiny in a Spring Boot service: a transaction around a part of a program, " +
                    "the operations of a use case in a log and in the metrics."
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
