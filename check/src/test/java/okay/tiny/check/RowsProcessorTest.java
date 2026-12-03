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
 * The check, as a user's build has it: javac given the processor's path alone. Each program of src/test/plain is
 * refused by javac, and the check says plainly why, as its first line names; a program that runs compiles.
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

  /** The library's own files, copied into a code base as it offers, pass the check. */
  @Test
  void theLibrarysFilesPass() throws IOException {
    try (Stream<Path> files = Files.list(Path.of(System.getProperty("library")))) {
      Said said = javac(files.filter(f -> f.toString().endsWith(".java")).toArray(Path[]::new));
      assertTrue(said.compiled(), said.words());
    }
  }

  @Test
  void aProgramWhoseEffectsAreHandledCompiles() throws IOException {
    Path dir = Files.createTempDirectory("handled").resolve("check");
    Files.createDirectories(dir);
    Path file = Files.writeString(dir.resolve("Handled.java"), """
        package check;

        import static okay.tiny.Fx.*;

        import okay.tiny.Has;
        import okay.tiny.Std.Emit;
        import okay.tiny.Std.State;

        class Handled {
          interface Count { State<Integer, Count> state = State.of(Count.class); }
          interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

          static <R extends Count & Log> Comp<Integer, R> counted() {
            return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
          }

          @SuppressWarnings("unchecked")
          static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
              Handler<Count, X, A, ? super M> h) {
            return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
          }

          @SuppressWarnings("unchecked")
          static <R, P, M extends P, X, A, B> Has<R, M, ? extends Log, X, B> log(Has<R, P, M, A, B> in,
              Handler<Log, X, A, ? super M> h) {
            return (Has<R, M, ? extends Log, X, B>) Has.put(in, h);
          }

          static final class Counted<V extends Count & Log> extends Has.Named<V> {
            Counted(Has.Fixed<? extends V> handlers) { super(handlers); }
          }

          static Integer ran() {
            return run(Has.<Integer>top().then(p -> log(p, Log.emit.to(System.out::println)))
                .then(p -> count(p, Count.state.local(3))).handle(counted()));
          }

          static <R extends Log> Comp<Integer, R> part() {
            return Has.<R, Integer>row().then(p -> count(p, Count.state.local(3))).handle(counted());
          }

          static Integer kept() {
            Counted<?> counted = Has.top().then(p -> log(p, Log.emit.to(System.out::println)))
                .then(p -> count(p, Count.state.local(3))).then(p -> Has.as(p, Counted::new));
            return counted.run(counted()) + counted.run(Count.state.get());
          }

          static Integer one() { return run(Count.state.<Count>get(), Count.state.local(3)); }
        }
        """);
    Said said = javac(file);
    assertTrue(said.compiled(), said.words());
  }
}
