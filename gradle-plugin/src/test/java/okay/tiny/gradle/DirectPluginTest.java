package okay.tiny.gradle;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A build of its own, the plugin's line its only word of okay-tiny: its @Direct method compiles, and runs. */
class DirectPluginTest {
  @TempDir Path project;

  /** A project whose build has the plugin's line alone. */
  void build(String repository) throws IOException {
    Files.writeString(project.resolve("settings.gradle.kts"), """
        pluginManagement {
          repositories {
            maven { url = uri("%s") }
            gradlePluginPortal()
          }
        }
        rootProject.name = "demo"
        """.formatted(repository));
    Files.writeString(project.resolve("build.gradle.kts"), """
        plugins {
          application
          id("io.github.okay-effects.direct") version "%s"
        }
        repositories {
          maven { url = uri("%s") }
          mavenCentral()
        }
        application { mainClass = "demo.Demo" }
        """.formatted(System.getProperty("version"), repository));
  }

  @Test
  void aBuildWithThePluginLineAlone() throws IOException {
    build(Path.of(System.getProperty("repository")).toUri().toString());
    Path source = project.resolve("src/main/java/demo/Demo.java");
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
        package demo;

        import static okay.tiny.Fx.*;
        import static okay.tiny.direct.Do.$;

        import java.util.Optional;
        import okay.tiny.Fx;
        import okay.tiny.Std.State;
        import okay.tiny.direct.Direct;

        public class Demo {
          interface Count { State<Integer, Count> state = State.of(Count.class); }

          @Direct
          static <R extends Count> Comp<Integer, R> sum(int n) {
            int total = 0;
            for (int i = 1; i <= n; i++) {
              $(Count.state.update(s -> s + 1));
              total += i;
            }
            return pure(total + $(Count.state.get()));
          }

          @Direct
          static Optional<Integer> half(Optional<Integer> given) {
            int x = $(given);
            return Optional.of(x / 2);
          }

          public static void main(String[] args) {
            System.out.println("sum " + run(Fx.<Integer>top().handler(Count.state.local(0)).handle(sum(4))));
            System.out.println("half " + half(Optional.of(42)).orElse(-1));
          }
        }
        """);
    BuildResult result = GradleRunner.create().withProjectDir(project.toFile()).withArguments("run", "-q")
        .forwardOutput().build();
    assertTrue(result.getOutput().contains("sum 14"), result.getOutput());
    assertTrue(result.getOutput().contains("half 21"), result.getOutput());
  }

  /** The check comes with it: a handler put with its type arguments written is refused, in any file. */
  @Test
  void aHandlerWithItsTypesWrittenIsRefused() throws IOException {
    build(Path.of(System.getProperty("repository")).toUri().toString());
    Path source = project.resolve("src/main/java/demo/Demo.java");
    Files.createDirectories(source.getParent());
    Files.writeString(source, """
        package demo;

        import static okay.tiny.Fx.*;

        import okay.tiny.Fx;
        import okay.tiny.Std.Emit;
        import okay.tiny.Std.State;

        public class Demo {
          interface Count { State<Integer, Count> state = State.of(Count.class); }
          interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

          static <R extends Count & Log> Comp<Integer, R> counted() {
            return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
          }

          static <R extends Count & Log> Integer sneaky() {
            return run(Fx.<Integer>top().<R, Integer>handler(Count.state.local(3)).handle(Demo.<R>counted()));
          }

          public static void main(String[] args) {}
        }
        """);
    BuildResult result = GradleRunner.create().withProjectDir(project.toFile()).withArguments("compileJava", "-q")
        .forwardOutput().buildAndFail();
    assertTrue(result.getOutput().contains("okay-tiny: a handler is put with its type arguments written"),
        result.getOutput());
  }
}
