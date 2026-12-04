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

dependencies {
    api(project(":"))
    // the check at compile time comes with direct style: on the processor path where this plugin is, it runs too.
    // api, so that the POM says it of scope compile: Maven resolves no runtime dependency onto a processor path
    api(project(":check"))
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // the plugin its own tests are compiled with: this module's classes, as a processor path
    testAnnotationProcessor(sourceSets.main.get().output)
    testAnnotationProcessor(project(":"))
    testAnnotationProcessor(project(":check"))
}

// The plugin works on javac's own trees, which jdk.compiler does not export: to compile it, and — below, and in
// every build that uses it — to run javac with it.
val javacTrees = listOf("api", "code", "tree", "util").map {
    "--add-exports=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED"
}

tasks.compileJava {
    options.compilerArgs.addAll(javacTrees + listOf("-Xlint:all", "-Werror"))
}

tasks.compileTestJava {
    options.compilerArgs.addAll(listOf("-Xplugin:OkayDirect", "-Xlint:all", "-Xlint:-processing", "-Werror"))
    options.isFork = true
    options.forkOptions.jvmArgs = (options.forkOptions.jvmArgs ?: emptyList()) + javacTrees
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:none", "-quiet")
    (options as StandardJavadocDocletOptions).addMultilineStringsOption("-add-exports").value =
        listOf("api", "code", "tree", "util").map { "jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" }
}

// -PjavacJdk=26: the tests compiled — so the plugin run — by the javac of another JDK, and run on it. javac's trees
// change between JDKs (JCBlock.endpos is bracePos in 26), and a build that uses the plugin runs the javac it has.
val javacJdk = (findProperty("javacJdk") as String?)?.toInt()
if (javacJdk != null) {
    tasks.compileTestJava {
        javaCompiler = javaToolchains.compilerFor { languageVersion = JavaLanguageVersion.of(javacJdk) }
        options.release = 21
    }
    tasks.test {
        javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(javacJdk) }
    }
}

// src/test/negative: methods the plugin must refuse, each for the reason its first line names
tasks.test {
    useJUnitPlatform()
    jvmArgs(listOf("-Xss256k", "-Xmx64m") + javacTrees)
    inputs.dir("src/test/negative")
    systemProperty("negative", file("src/test/negative").path)
    systemProperty("plugin", sourceSets.main.get().output.asPath)
    // RandomProgramsTest: -PfuzzSeed=n for other programs than the fixed ones
    (findProperty("fuzzSeed") as String?)?.let { systemProperty("fuzz.seed", it) }
}

publishing {
    publications {
        create<MavenPublication>("okayTinyDirect") {
            artifactId = "okay-tiny-direct"
            from(components["java"])
            pom {
                name = "okay-tiny-direct"
                description = "Direct style for okay-tiny: a javac plugin that rewrites methods marked @Direct " +
                    "into chains of flatMap."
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

// ./gradlew :direct:jmh [-Pbench=DirectBench.loop]: direct style against the same programs by hand (src/jmh), its
// methods rewritten by the plugin as a build's are
val jmh: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

dependencies {
    "jmhImplementation"(project(":"))
    "jmhImplementation"("org.openjdk.jmh:jmh-core:1.37")
    "jmhAnnotationProcessor"("org.openjdk.jmh:jmh-generator-annprocess:1.37")
    "jmhAnnotationProcessor"(sourceSets.main.get().output)
    "jmhAnnotationProcessor"(project(":"))
}

tasks.named<JavaCompile>("compileJmhJava") {
    options.compilerArgs.add("-Xplugin:OkayDirect")
    options.isFork = true
    options.forkOptions.jvmArgs = (options.forkOptions.jvmArgs ?: emptyList()) + javacTrees
}

tasks.register<JavaExec>("jmh") {
    group = "verification"
    description = "Runs the JMH benchmarks of direct style: ns a turn."
    classpath = jmh.runtimeClasspath
    mainClass = "org.openjdk.jmh.Main"
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
    args(((findProperty("bench") as String?) ?: "DirectBench").split(" "))   // -Pbench="DirectBench -f 3"
}
