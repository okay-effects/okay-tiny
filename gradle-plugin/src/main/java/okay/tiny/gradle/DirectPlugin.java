package okay.tiny.gradle;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.tasks.compile.JavaCompile;

/**
 * {@code plugins { id("io.github.okay-effects.direct") }}: a Java build compiles its methods marked @Direct with the
 * okay-tiny-direct plugin of javac — the library as a dependency and as the compiler's processor path,
 * {@code -Xplugin:OkayDirect}, and javac run apart, given the packages of its own trees the plugin works on.
 */
public class DirectPlugin implements Plugin<Project> {
  /** The packages of javac the plugin works on, which jdk.compiler does not export. */
  static final List<String> TREES = List.of("api", "code", "tree", "util");

  /** Made by Gradle. */
  public DirectPlugin() {}

  @Override
  public void apply(Project project) {
    project.getPluginManager().withPlugin("java", java -> {
      String library = "io.github.okay-effects:okay-tiny-direct:" + version();
      for (String configuration : List.of("implementation", "annotationProcessor", "testAnnotationProcessor")) {
        project.getDependencies().add(configuration, library);
      }
      project.getTasks().withType(JavaCompile.class).configureEach(compile -> {
        compile.getOptions().getCompilerArgs().add("-Xplugin:OkayDirect");
        compile.getOptions().setFork(true);
        List<String> arguments = new ArrayList<>();
        List<String> given = compile.getOptions().getForkOptions().getJvmArgs();
        if (given != null) arguments.addAll(given);
        for (String tree : TREES) {
          arguments.add("--add-exports=jdk.compiler/com.sun.tools.javac." + tree + "=ALL-UNNAMED");
        }
        compile.getOptions().getForkOptions().setJvmArgs(arguments);
      });
    });
  }

  /** The library's version: this plugin's, written into it when it was built. */
  static String version() {
    try (InputStream in = DirectPlugin.class.getResourceAsStream("version.txt")) {
      if (in == null) throw new IllegalStateException("the plugin has no version.txt");
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
    } catch (IOException unread) {
      throw new UncheckedIOException(unread);
    }
  }
}
