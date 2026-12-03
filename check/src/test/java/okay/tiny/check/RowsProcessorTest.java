package okay.tiny.check;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintStream;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * The check, as a user's build has it: javac given the processor's path alone. Each program of src/test/negative
 * must be refused for the reason its first line names; the same programs with the type arguments left to javac,
 * and a program that runs, compile.
 */
class RowsProcessorTest {
  /** javac on these files with the processor: what it said, and whether it compiled. */
  static Said javac(Path... files) throws IOException {
    JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    StringWriter said = new StringWriter();
    Path out = Files.createTempDirectory("check");
    List<String> arguments = new java.util.ArrayList<>(List.of("-processorpath", System.getProperty("processor"),
        "-cp", System.getProperty("java.class.path"), "-d", out.toString()));
    for (Path file : files) arguments.add(file.toString());
    int result = javac.run(null, null, new PrintStream(new java.io.OutputStream() {
      @Override public void write(int b) { said.write(b); }
    }), arguments.toArray(String[]::new));
    return new Said(result == 0, said.toString());
  }

  record Said(boolean compiled, String words) {}

  @TestFactory
  Stream<DynamicTest> refused() throws IOException {
    Path programs = Path.of(System.getProperty("negative"));
    try (Stream<Path> files = Files.list(programs)) {
      List<Path> all = files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
      assertFalse(all.isEmpty());
      return all.stream().map(f -> DynamicTest.dynamicTest(f.getFileName().toString(), () -> {
        String expected = Files.readAllLines(f).get(0).substring("// javac: ".length());
        Said said = javac(f);
        assertFalse(said.compiled(), f.getFileName() + " compiles, and must not");
        assertTrue(said.words().contains(expected), f.getFileName() + " is refused, not for that:\n" + said.words());
        for (String line : said.words().split("\n")) {        // the check's alone: javac finds nothing wrong here
          assertTrue(!line.contains(" error: ") || line.contains("okay-tiny: "), "not the check's:\n" + said.words());
        }
      }));
    }
  }

  /** An effect left unhandled: javac refuses it in its own words, and the check says which effect, plainly. */
  @TestFactory
  Stream<DynamicTest> plainWords() throws IOException {
    try (Stream<Path> files = Files.list(Path.of(System.getProperty("plain")))) {
      return files.filter(f -> f.toString().endsWith(".java")).sorted().toList().stream()
          .map(f -> DynamicTest.dynamicTest(f.getFileName().toString(), () -> {
            String expected = Files.readAllLines(f).get(0).substring("// javac and the check: ".length());
            Said said = javac(f);
            assertFalse(said.compiled(), f.getFileName() + " compiles, and must not");
            assertTrue(said.words().contains(expected), "not said:\n" + said.words());
            assertTrue(said.words().split(" error: ").length - 1 >= 2, "javac's own words too:\n" + said.words());
          }));
    }
  }

  /** The same programs with javac inferring the set: refused by javac itself, for Log left without a handler. */
  @TestFactory
  Stream<DynamicTest> inferredIsJavacsOwnRefusal() throws IOException {
    Path programs = Path.of(System.getProperty("negative"));
    Path dir = Files.createTempDirectory("inferred");
    try (Stream<Path> files = Files.list(programs)) {
      return files.filter(f -> f.toString().endsWith(".java")).filter(RowsProcessorTest::writesTypes).sorted()
          .toList().stream()
          .map(f -> DynamicTest.dynamicTest(f.getFileName().toString(), () -> {
            String source = Files.readString(f).replace(".<R, Integer>handler(", ".handler(")
                .replace(".<R>handler(", ".handler(");
            Path copy = Files.writeString(dir.resolve(f.getFileName()), source);
            Said said = javac(copy);
            assertFalse(said.compiled(), "inferred, Log is still not handled:\n" + said.words());
            assertTrue(said.words().lines().anyMatch(line -> line.contains(" error: ") && !line.contains("okay-tiny: ")),
                "javac's own words:\n" + said.words());
            assertFalse(said.words().contains("type arguments written"), "none written:\n" + said.words());
          }));
    }
  }

  /** The library's own files, copied into a code base as it offers, pass the check. */
  @Test
  void theLibrarysFilesPass() throws IOException {
    try (Stream<Path> files = Files.list(Path.of(System.getProperty("library")))) {
      Said said = javac(files.filter(f -> f.toString().endsWith(".java")).toArray(Path[]::new));
      assertTrue(said.compiled(), said.words());
    }
  }

  static boolean writesTypes(Path file) {
    try {
      return Files.readString(file).contains(">handler(");
    } catch (IOException unread) {
      throw new java.io.UncheckedIOException(unread);
    }
  }

  @Test
  void aProgramWhoseEffectsAreHandledCompiles() throws IOException {
    Path dir = Files.createTempDirectory("handled").resolve("check");
    Files.createDirectories(dir);
    Path file = Files.writeString(dir.resolve("Handled.java"), """
        package check;

        import static okay.tiny.Fx.*;

        import okay.tiny.Fx;
        import okay.tiny.Std.Emit;
        import okay.tiny.Std.State;

        class Handled {
          interface Count { State<Integer, Count> state = State.of(Count.class); }
          interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

          static <R extends Count & Log> Comp<Integer, R> counted() {
            return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
          }

          static Integer ran() {
            return run(Fx.<Integer>top().handler(Log.emit.to(System.out::println)).handler(Count.state.local(3))
                .handle(counted()));
          }

          static Integer one() { return run(Count.state.<Count>get(), Count.state.local(3)); }

          static Integer several() { return run(counted(), Log.emit.to(System.out::println), Count.state.local(3)); }
        }
        """);
    Said said = javac(file);
    assertTrue(said.compiled(), said.words());
  }
}
