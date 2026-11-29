package okay.tiny.sugar;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import okay.tiny.sugar.processor.SugarProcessor;
import org.junit.jupiter.api.Test;

/** What the processor refuses, and in which words: each source is compiled here, with the processor. */
class RefusedTest {
  private static String errors(String source) {
    var compiler = ToolProvider.getSystemJavaCompiler();
    var seen = new DiagnosticCollector<JavaFileObject>();
    JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///T.java"), JavaFileObject.Kind.SOURCE) {
      @Override
      public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
    };
    var options = List.of("-proc:only", "-classpath", System.getProperty("java.class.path"));
    var task = compiler.getTask(null, null, seen, options, null, List.of(file));
    task.setProcessors(List.of(new SugarProcessor()));
    boolean ok = task.call();
    StringBuilder out = new StringBuilder();
    for (var d : seen.getDiagnostics()) if (d.getKind() == Diagnostic.Kind.ERROR) out.append(d.getMessage(null));
    assertFalse(ok && out.isEmpty(), "compiled, and should not have");
    return out.toString();
  }

  private static void refused(String source, String words) {
    String errors = errors("import okay.tiny.sugar.*; import okay.tiny.Fx.Op;\n" + source);
    assertTrue(errors.contains(words), errors);
  }

  /** A file with a marked effect and its use, compiled as a strict build does, the processor on: no warning. */
  @Test
  void whatIsGeneratedCompilesUnderTheStrictest() throws Exception {
    var compiler = ToolProvider.getSystemJavaCompiler();
    var seen = new DiagnosticCollector<JavaFileObject>();
    String source = "package p;\nimport okay.tiny.Fx;\nimport okay.tiny.Fx.Op;\nimport okay.tiny.sugar.Effect;\n"
        + "public class T {\n"
        + "  @Effect public sealed interface Bank {\n"
        + "    record Balance(String account) implements Bank, Op<Long, Bank> {}\n"
        + "    record Move(String from, String to, long amount) implements Bank, Op<Void, Bank> {}\n"
        + "    record Any<X>(String why) implements Bank, Op<X, Bank> {}\n"
        + "  }\n"
        + "  static <R extends Bank> Fx.Comp<Long, R> twice(String a) {\n"
        + "    return BankOps.<R>balance(a).flatMap(x -> BankOps.<R>balance(a).map(y -> x + y));\n"
        + "  }\n"
        + "}\n";
    JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///p/T.java"), JavaFileObject.Kind.SOURCE) {
      @Override
      public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
    };
    java.nio.file.Path out = java.nio.file.Files.createTempDirectory("sugar");
    var options = List.of("-Xlint:all", "-Werror", "-d", out.toString(), "-s", out.toString(),
        "-classpath", System.getProperty("java.class.path"));
    var task = compiler.getTask(null, null, seen, options, null, List.of(file));
    task.setProcessors(List.of(new SugarProcessor()));
    boolean ok = task.call();
    assertTrue(ok && seen.getDiagnostics().isEmpty(), seen.getDiagnostics().toString());
    assertTrue(java.nio.file.Files.exists(out.resolve("p/BankOps.java")));
  }

  @Test
  void anEffectIsASealedInterface() {
    refused("@Effect interface T { long price(String item); }", "a sealed interface whose operations are records");
    refused("@Effect class T {}", "a sealed interface whose operations are records");
  }

  @Test
  void anEffectHasOperations() {
    refused("@Effect sealed interface T { record Plain(String s) implements T {} }", "has no operations");
  }

  @Test
  void anEffectWithTypeParameters() {
    refused("@Effect sealed interface S<X> { record Get<X>() implements S<X>, Op<X, S<X>> {} }", "type parameters");
  }

  @Test
  void anOperationOfAnotherEffect() {
    refused("sealed interface Other { record O() implements Other, Op<Long, Other> {} }\n"
        + "@Effect sealed interface T { record Get() implements T, Op<Long, Other> {} }", "not of T");
  }
}
