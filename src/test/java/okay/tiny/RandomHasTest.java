package okay.tiny;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/**
 * What javac says of handlers put by Has, against what the sets say. Random cases, each a method: handlers in a random
 * order, each of an effect and asking others in its clauses, around a program that asks some; or the same kept by a
 * class that names some effects (Has.Named); or put around a part, some effects staying outside (row()). javac must
 * refuse a case exactly where the sets do: a handler asks what is not put around it (or stays), the program asks what
 * is not put (or stays), the name names what is not put, the program asks what is not named. All the cases are one
 * file, compiled once; a case is refused where an error is among its lines.
 */
class RandomHasTest {
  static final int EFFECTS = 5;
  static final int CASES = 300;

  /**
   * A handler: its effect, and what its clauses ask; or, asking none, of the row Object, a type and no variable —
   * put only first at the top, where Object is what is around it.
   */
  record Put(int effect, Set<Integer> asks, boolean object) {
    String handler() { return "h" + effect + "_" + (object ? "object" : name(asks)); }
  }

  /**
   * A case: the handlers, the outermost first; the program's effects; the effects named, or none (run at the top);
   * or, put around a part of a program, the effects that stay outside (row()), or none.
   */
  record Case(List<Put> puts, Set<Integer> program, Set<Integer> named, Set<Integer> stays) {
    boolean holds() {
      Set<Integer> around = new HashSet<>(stays == null ? Set.of() : stays);
      boolean first = true;
      for (Put put : puts) {
        // a handler's row is exactly what is around it: one of the row Object only first, at the top — else its
        // rest, typed as asking nothing, would ask what is around it, and could be run by itself
        if (put.object() && !(first && stays == null)) return false;
        first = false;
        if (!around.containsAll(put.asks())) return false;
        around.add(put.effect());
      }
      if (named == null) return around.containsAll(program);
      return around.containsAll(named) && named.containsAll(program);
    }
  }

  static Set<Integer> some(Random random, int most, Set<Integer> but) {
    Set<Integer> out = new TreeSet<>();
    int n = random.nextInt(most + 1);
    for (int i = 0; i < n * 2 && out.size() < n; i++) {
      int e = random.nextInt(EFFECTS);
      if (!but.contains(e)) out.add(e);
    }
    return out;
  }

  static Case aCase(Random random) {
    List<Put> puts = new ArrayList<>();
    int n = random.nextInt(EFFECTS + 1);
    for (int i = 0; i < n; i++) {
      int effect = random.nextInt(EFFECTS);
      Set<Integer> asks = random.nextInt(3) == 0 ? some(random, 2, Set.of(effect)) : Set.of();
      puts.add(new Put(effect, asks, asks.isEmpty() && random.nextInt(i == 0 ? 3 : 15) == 0));   // first, mostly
    }
    Set<Integer> program = some(random, 3, Set.of());
    Set<Integer> named = random.nextBoolean() ? null : some(random, 4, Set.of());
    if (named != null && named.isEmpty()) named = null;                                // none named: at the top
    Set<Integer> stays = named == null && random.nextBoolean() ? some(random, 3, Set.of()) : null;
    return new Case(puts, program, named, stays);
  }

  static String name(Set<Integer> effects) {
    return effects.isEmpty() ? "none" : effects.stream().map(String::valueOf).collect(Collectors.joining());
  }

  static String bound(Set<Integer> effects) {
    return effects.isEmpty() ? "" : " extends " + effects.stream().map(e -> "E" + e).collect(Collectors.joining(" & "));
  }

  /** The file, and where each case's lines begin and end. */
  static String source(List<Case> cases, int[][] lines) {
    StringBuilder s = new StringBuilder();
    List<String> head = new ArrayList<>(List.of("package fuzz;", "", "import static okay.tiny.Fx.*;", "",
        "import okay.tiny.Has;", "", "@SuppressWarnings(\"unchecked\")", "class Cases {"));
    for (int e = 0; e < EFFECTS; e++) {
      head.add("  sealed interface E" + e + " { record Do() implements E" + e + ", Op<Integer, E" + e + "> {} }");
      head.add("  static <R, P, M extends P, X, A, B> Has<R, M, ? extends E" + e + ", X, B> put" + e
          + "(Has<R, P, M, A, B> in, Handler<E" + e + ", X, A, M> h) { return (Has<R, M, ? extends E" + e
          + ", X, B>) Has.put(in, h); }");
    }
    Set<String> handlers = new TreeSet<>(), programs = new TreeSet<>(), names = new TreeSet<>();
    for (Case c : cases) {
      for (Put p : c.puts()) {
        String h = p.handler();
        if (handlers.add(h)) {
          String row = p.object() ? "Object" : "R";
          head.add("  static <B" + (p.object() ? "" : ", R" + bound(p.asks())) + "> Handler<E" + p.effect()
              + ", B, B, " + row + "> " + h
              + "() { return handling(E" + p.effect() + ".class, op -> switch (op) { case E" + p.effect()
              + ".Do o -> answer(o, 1); }); }");
        }
      }
      String prog = "p_" + name(c.program());
      if (programs.add(prog)) {
        head.add("  static <R" + bound(c.program()) + "> Comp<Integer, R> " + prog + "() { return pure(1); }");
      }
      if (c.named() != null && names.add("N_" + name(c.named()))) {
        String n = "N_" + name(c.named());
        head.add("  static final class " + n + "<V" + bound(c.named()) + "> extends Has.Named<V> { " + n
            + "(Has.Fixed<? extends V> h) { super(h); } }");
      }
    }
    for (String line : head) s.append(line).append('\n');
    int line = head.size() + 1;
    for (int i = 0; i < cases.size(); i++) {
      Case c = cases.get(i);
      StringBuilder chain = new StringBuilder(c.stays() != null ? "Has.<R, Integer>row()"
          : c.named() == null ? "Has.<Integer>top()" : "Has.top()");
      for (Put p : c.puts()) {
        chain.append("\n        .then(p -> put").append(p.effect()).append("(p, ").append(p.handler()).append("()))");
      }
      String body;
      if (c.stays() != null) {
        body = "    return " + chain + "\n        .handle(p_" + name(c.program()) + "());\n";
      } else if (c.named() == null) {
        body = "    return run(" + chain + "\n        .handle(p_" + name(c.program()) + "()));\n";
      } else {
        String n = "N_" + name(c.named());
        body = "    " + n + "<?> kept = " + chain + "\n        .then(p -> Has.as(p, " + n + "::new));\n"
            + "    return kept.run(p_" + name(c.program()) + "());\n";
      }
      String method = (c.stays() != null ? "  static <R" + bound(c.stays()) + "> Comp<Integer, R> c"
          : "  static Integer c") + i + "() {\n" + body + "  }\n";
      lines[i][0] = line;
      line += (int) method.chars().filter(ch -> ch == '\n').count();
      lines[i][1] = line - 1;
      s.append(method);
    }
    return s.append("}\n").toString();
  }

  /** The lines javac said an error at. */
  static Set<Long> errors(String source) throws Exception {
    var compiler = ToolProvider.getSystemJavaCompiler();
    var seen = new DiagnosticCollector<JavaFileObject>();
    URI cases = URI.create("string:///fuzz/Cases.java");
    JavaFileObject file = new SimpleJavaFileObject(cases, JavaFileObject.Kind.SOURCE) {
      @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
    };
    Path out = Files.createTempDirectory("random-has");
    var task = compiler.getTask(null, null, seen, List.of("-proc:none", "-Xmaxerrs", "100000", "-d", out.toString(),
        "-classpath", System.getProperty("java.class.path")), null, List.of(file));
    task.call();
    Set<Long> at = new HashSet<>();
    for (var d : seen.getDiagnostics()) {
      if (d.getKind() != Diagnostic.Kind.ERROR) continue;
      // javac says some errors a second time with no place, of a lambda attributed again: each case is judged by
      // the errors at its own lines, and every case refused has one there
      if (d.getLineNumber() >= 0) at.add(d.getLineNumber());
    }
    return at;
  }

  static long seed() { return Long.getLong("fuzz.seed", 20261203); }

  @Test
  void javacRefusesExactlyWhatTheSetsDo() throws Exception {
    Random random = new Random(seed() * 7 + 1);
    List<Case> cases = new ArrayList<>();
    for (int i = 0; i < CASES; i++) cases.add(aCase(random));
    int[][] lines = new int[CASES][2];
    String source = source(cases, lines);
    Set<Long> errors = errors(source);
    int refused = 0, held = 0;
    List<String> wrong = new ArrayList<>();
    for (int i = 0; i < CASES; i++) {
      boolean said = false;
      for (long l = lines[i][0]; l <= lines[i][1]; l++) said |= errors.contains(l);
      Case c = cases.get(i);
      if (said) refused++; else held++;
      if (said == c.holds()) {
        wrong.add("c" + i + " " + (said ? "refused, and holds" : "compiles, and does not hold") + ": " + c);
      }
    }
    // an error outside every case is the file's own: none may be
    Set<Long> inCases = new HashSet<>();
    for (int[] r : lines) for (long l = r[0]; l <= r[1]; l++) inCases.add(l);
    for (long l : errors) {
      if (!inCases.contains(l)) fail("seed " + seed() + ": an error at line " + l + " of no case\n" + source);
    }
    if (!wrong.isEmpty()) fail("seed " + seed() + ": " + wrong.size() + " cases:\n" + String.join("\n", wrong));
    assertTrue(refused > CASES / 10 && held > CASES / 10, "refused " + refused + ", held " + held);
  }
}
