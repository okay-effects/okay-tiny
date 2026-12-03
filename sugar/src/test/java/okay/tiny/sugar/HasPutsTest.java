package okay.tiny.sugar;

import static okay.tiny.Fx.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import okay.tiny.Has;
import okay.tiny.Std.Emit;
import okay.tiny.Std.Final;
import okay.tiny.Std.State;
import okay.tiny.sugar.processor.SugarProcessor;
import org.junit.jupiter.api.Test;

/**
 * Each effect marked @Effect is given put — any handler of it among those of a Has — so that javac alone checks
 * that a program's effects are answered, and no one writes the three lines a effect. An effect said of a template
 * is given put alone.
 */
class HasPutsTest {
  @Effect interface Count { State<Integer, Count> state = State.of(Count.class); }
  @Effect interface Log { Emit<String, Log> emit = Emit.of(Log.class); }
  @Effect sealed interface Clock {
    record Now() implements Clock, Op<Long, Clock> {}
  }

  static <R extends Count & Log & Clock> Comp<String, R> stamped() {
    return ClockOps.<R>now().flatMap(t -> Count.state.<R>get().flatMap(n ->
        Log.emit.<R>tell("at " + t).map(x -> n + "@" + t)));
  }

  @Test
  void eachEffectPutByItsOwnFunction() {
    List<String> log = new ArrayList<>();
    String said = run(Has.<String>top().then(p -> ClockOps.put(p, ClockOps.answeredBy(() -> 7L)))
        .then(p -> LogOps.put(p, Log.emit.to(log::add))).then(p -> CountOps.put(p, Count.state.local(3)))
        .handle(stamped()));
    assertEquals("3@7", said);
    assertEquals(List.of("at 7"), log);
    Final<Integer, String> both = run(Has.<Final<Integer, String>>top()
        .then(p -> ClockOps.put(p, ClockOps.answeredBy(() -> 8L))).then(p -> LogOps.put(p, Log.emit.to(x -> {})))
        .then(p -> CountOps.put(p, Count.state.from(4))).handle(stamped()));
    assertEquals(new Final<>(4, "4@8"), both);
  }

  /** A handler forgotten: javac refuses the run, in its own words — no processor of the check is here. */
  @Test
  void aForgottenHandlerDoesNotCompile() {
    String source = "package p;\nimport static okay.tiny.Fx.*;\nimport okay.tiny.Has;\nimport okay.tiny.Std.State;\n"
        + "import okay.tiny.Std.Emit;\nimport okay.tiny.sugar.Effect;\n"
        + "public class T {\n"
        + "  @Effect public interface Count { State<Integer, Count> state = State.of(Count.class); }\n"
        + "  @Effect public interface Log { Emit<String, Log> emit = Emit.of(Log.class); }\n"
        + "  static <R extends Count & Log> Comp<Integer, R> counted() {\n"
        + "    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell(\"x\").map(x -> n));\n"
        + "  }\n"
        + "  static Integer ran() {\n"
        + "    return run(Has.<Integer>top().then(p -> CountOps.put(p, Count.state.local(3))).handle(counted()));\n"
        + "  }\n"
        + "}\n";
    var compiler = ToolProvider.getSystemJavaCompiler();
    var seen = new DiagnosticCollector<JavaFileObject>();
    JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///p/T.java"), JavaFileObject.Kind.SOURCE) {
      @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
    };
    try {
      java.nio.file.Path out = java.nio.file.Files.createTempDirectory("sugar-has");
      var task = compiler.getTask(null, null, seen, List.of("-d", out.toString(), "-s", out.toString(),
          "-classpath", System.getProperty("java.class.path")), null, List.of(file));
      task.setProcessors(List.of(new SugarProcessor()));
      assertFalse(task.call(), "compiled, and should not have");
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
    StringBuilder errors = new StringBuilder();
    for (var d : seen.getDiagnostics()) if (d.getKind() == Diagnostic.Kind.ERROR) errors.append(d.getMessage(null));
    assertTrue(errors.toString().contains("incompatible bounds"), errors.toString());
  }
}
