package okay.tiny.direct;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * Random methods that give a monad — Optional, List, and a Writer of one's own — in direct style: each `$` the
 * monad's value, ifs, loops with break and continue, switches, early returns; compiled with the plugin, run, and
 * compared with an interpreter that means what the monad means: Optional, the first empty ends it; List, every
 * way, in order; Writer, a log in order.
 */
class RandomMonadsTest {
  static final int PROGRAMS = 150;
  static final int MOST_WAYS = 64;

  enum Kind {
    OPTIONAL("Optional<Integer>", "sel", "Optional.of"),
    LIST("List<Integer>", "two", "List.of"),
    WRITER("Writer<Integer>", "w", "Writer.pure");

    final String type, ask, pure;

    Kind(String type, String ask, String pure) { this.type = type; this.ask = ask; this.pure = pure; }
  }

  // ---- a program

  sealed interface E {}
  record Lit(int n) implements E {}
  record Var(int i) implements E {}
  record Bin(char op, E a, E b) implements E {}
  record Ask(E a, E b) implements E {}                // $(sel(a, b)), $(two(a, b)), $(w(a, b))
  record Cond(C c, E a, E b) implements E {}

  sealed interface C {}
  record Less(E a, E b) implements C {}
  record And(C a, C b) implements C {}
  record Or(C a, C b) implements C {}

  sealed interface S {}
  record Assign(int v, E e) implements S {}
  record If(C c, List<S> yes, List<S> no) implements S {}
  record For(int id, int n, List<S> body) implements S {}
  record While(int id, E bound, List<S> body) implements S {}
  record Break(C c) implements S {}
  record Continue(C c) implements S {}
  record Switch(E on, List<List<S>> cases) implements S {}
  record ReturnIf(C c, E a, E b) implements S {}       // if (c) return sel(a, b);

  record Program(List<S> body, E result) {}

  static final class Maker {
    final Random random;
    int ids;
    Maker(long seed) { random = new Random(seed); }

    E expr(int depth) {
      return switch (random.nextInt(depth <= 0 ? 2 : 7)) {
        case 0 -> new Lit(random.nextInt(7) - 2);
        case 1 -> new Var(random.nextInt(3));
        case 2, 3 -> new Ask(expr(depth - 1), expr(depth - 1));
        case 4 -> new Bin("+-*".charAt(random.nextInt(3)), expr(depth - 1), expr(depth - 1));
        case 5 -> new Cond(cond(depth - 1), expr(depth - 1), expr(depth - 1));
        default -> new Var(random.nextInt(3));
      };
    }

    C cond(int depth) {
      return switch (random.nextInt(depth <= 0 ? 1 : 4)) {
        case 0, 1 -> new Less(expr(depth - 1), expr(depth - 1));
        case 2 -> new And(cond(depth - 1), cond(depth - 1));
        default -> new Or(cond(depth - 1), cond(depth - 1));
      };
    }

    List<S> block(int depth, boolean inLoop) {
      List<S> out = new ArrayList<>();
      int n = 1 + random.nextInt(3);
      for (int i = 0; i < n; i++) out.add(statement(depth, inLoop));
      return out;
    }

    S statement(int depth, boolean inLoop) {
      return switch (random.nextInt(depth <= 0 ? 2 : 10)) {
        case 0, 1 -> new Assign(random.nextInt(3), expr(2));
        case 2, 3 -> new If(cond(1), block(depth - 1, inLoop), block(depth - 1, inLoop));
        case 4 -> new For(ids++, 1 + random.nextInt(3), block(depth - 1, true));
        case 5 -> new While(ids++, expr(1), block(depth - 1, true));
        case 6 -> inLoop ? new Break(cond(1)) : new Assign(random.nextInt(3), expr(1));
        case 7 -> inLoop ? new Continue(cond(1)) : new Assign(random.nextInt(3), expr(1));
        case 8 -> {
          List<List<S>> cases = new ArrayList<>();
          for (int i = 0; i < 3; i++) cases.add(block(depth - 1, false));
          yield new Switch(expr(1), cases);
        }
        default -> new ReturnIf(cond(1), expr(1), expr(1));
      };
    }

    Program program() { return new Program(block(random.nextInt(4) == 0 ? 3 : 2, false), expr(2)); }
  }

  // ---- as Java

  static String java(E e, Kind kind) {
    return switch (e) {
      case Lit l -> l.n() < 0 ? "(" + l.n() + ")" : "" + l.n();
      case Var v -> "x" + v.i();
      case Bin b -> "(" + java(b.a(), kind) + " " + b.op() + " " + java(b.b(), kind) + ")";
      case Ask a -> "$(" + kind.ask + "(" + java(a.a(), kind) + ", " + java(a.b(), kind) + "))";
      case Cond c -> "(" + java(c.c(), kind) + " ? " + java(c.a(), kind) + " : " + java(c.b(), kind) + ")";
    };
  }

  static String java(C c, Kind kind) {
    return switch (c) {
      case Less l -> "(" + java(l.a(), kind) + " < " + java(l.b(), kind) + ")";
      case And a -> "(" + java(a.a(), kind) + " && " + java(a.b(), kind) + ")";
      case Or o -> "(" + java(o.a(), kind) + " || " + java(o.b(), kind) + ")";
    };
  }

  static void java(List<S> block, String in, StringBuilder out, Kind kind) {
    for (S s : block) java(s, in, out, kind);
  }

  static void java(S s, String in, StringBuilder out, Kind kind) {
    switch (s) {
      case Assign a -> out.append(in).append("x").append(a.v()).append(" = ").append(java(a.e(), kind))
          .append(";\n");
      case If i -> {
        out.append(in).append("if ").append(java(i.c(), kind)).append(" {\n");
        java(i.yes(), in + "  ", out, kind);
        out.append(in).append("} else {\n");
        java(i.no(), in + "  ", out, kind);
        out.append(in).append("}\n");
      }
      case For f -> {
        String i = "i" + f.id();
        out.append(in).append("for (int ").append(i).append(" = 0; ").append(i).append(" < ").append(f.n())
            .append("; ").append(i).append("++) {\n");
        java(f.body(), in + "  ", out, kind);
        out.append(in).append("}\n");
      }
      case While w -> {
        String n = "w" + w.id();
        out.append(in).append("int ").append(n).append(" = 0;\n");
        out.append(in).append("while (").append(n).append(" < (").append(java(w.bound(), kind))
            .append(") % 4) {\n");
        out.append(in).append("  ").append(n).append("++;\n");
        java(w.body(), in + "  ", out, kind);
        out.append(in).append("}\n");
      }
      case Break b -> out.append(in).append("if ").append(java(b.c(), kind)).append(" break;\n");
      case Continue c -> out.append(in).append("if ").append(java(c.c(), kind)).append(" continue;\n");
      case Switch w -> {
        out.append(in).append("switch (((").append(java(w.on(), kind)).append(") % 3 + 3) % 3) {\n");
        for (int i = 0; i < w.cases().size(); i++) {
          out.append(in).append("  ").append(i == w.cases().size() - 1 ? "default" : "case " + i).append(" -> {\n");
          java(w.cases().get(i), in + "    ", out, kind);
          out.append(in).append("  }\n");
        }
        out.append(in).append("}\n");
      }
      case ReturnIf r -> out.append(in).append("if ").append(java(r.c(), kind)).append(" return ").append(kind.ask)
          .append("(").append(java(r.a(), kind)).append(", ").append(java(r.b(), kind)).append(");\n");
    }
  }

  static String java(Program p, int n, Kind kind) {
    StringBuilder out = new StringBuilder();
    out.append("  @Direct\n  static ").append(kind.type).append(" p").append(n).append("() {\n");
    out.append("    int x0 = 0;\n    int x1 = 1;\n    int x2 = 2;\n");
    java(p.body(), "    ", out, kind);
    out.append("    return ").append(kind.pure).append("(").append(java(p.result(), kind)).append(");\n  }\n");
    return out.toString();
  }

  static String source(List<Program> programs, Kind kind) {
    StringBuilder out = new StringBuilder("""
        package fuzz;

        import static okay.tiny.direct.Do.$;

        import java.util.ArrayList;
        import java.util.List;
        import java.util.Optional;
        import okay.tiny.Monads;
        import okay.tiny.direct.Direct;

        public class Monadic {
          public record Writer<A>(A value, List<String> log) implements Monads.Monadic<A> {
            public static <A> Writer<A> pure(A value) { return new Writer<>(value, List.of()); }

            public static <A, B> Writer<B> bind(Writer<A> first, java.util.function.Function<A, Writer<B>> next) {
              Writer<B> then = next.apply(first.value());
              List<String> both = new ArrayList<>(first.log());
              both.addAll(then.log());
              return new Writer<>(then.value(), both);
            }
          }

          static Optional<Integer> sel(int a, int b) { return b % 3 == 0 ? Optional.empty() : Optional.of(a); }

          static List<Integer> two(int a, int b) { return b % 4 == 0 ? List.of() : List.of(a, b); }

          static Writer<Integer> w(int a, int b) { return new Writer<>(a, List.of("w" + b)); }

        """);
    for (int i = 0; i < programs.size(); i++) out.append(java(programs.get(i), i, kind)).append("\n");
    return out.append("}\n").toString();
  }

  // ---- what it means

  static final class More extends RuntimeException {
    private static final long serialVersionUID = 1;
    More() { super(null, null, false, false); }
  }
  static final class Ended extends RuntimeException {      // Optional: empty; List: no way
    private static final long serialVersionUID = 1;
    Ended() { super(null, null, false, false); }
  }
  static final class Broke extends RuntimeException {
    private static final long serialVersionUID = 1;
    Broke() { super(null, null, false, false); }
  }
  static final class Went extends RuntimeException {
    private static final long serialVersionUID = 1;
    Went() { super(null, null, false, false); }
  }
  static final class Returned extends RuntimeException {
    private static final long serialVersionUID = 1;
    final int a, b;
    Returned(int a, int b) { super(null, null, false, false); this.a = a; this.b = b; }
  }

  /** One way of a program: its choices given (List), its log (Writer). */
  static final class Meaning {
    final Kind kind;
    final List<Integer> choices;
    int chosen;
    final int[] x = {0, 1, 2};
    final List<String> log = new ArrayList<>();
    Meaning(Kind kind, List<Integer> choices) { this.kind = kind; this.choices = choices; }

    int ask(int a, int b) {
      switch (kind) {
        case OPTIONAL -> {
          if (b % 3 == 0) throw new Ended();
          return a;
        }
        case LIST -> {
          if (b % 4 == 0) throw new Ended();
          if (chosen == choices.size()) throw new More();
          return choices.get(chosen++) == 0 ? a : b;
        }
        default -> {
          log.add("w" + b);
          return a;
        }
      }
    }

    int eval(E e) {
      return switch (e) {
        case Lit l -> l.n();
        case Var v -> x[v.i()];
        case Bin b -> {
          int p = eval(b.a());
          int q = eval(b.b());
          yield switch (b.op()) {
            case '+' -> p + q;
            case '-' -> p - q;
            default -> p * q;
          };
        }
        case Ask a -> {
          int p = eval(a.a());
          int q = eval(a.b());
          yield ask(p, q);
        }
        case Cond c -> test(c.c()) ? eval(c.a()) : eval(c.b());
      };
    }

    boolean test(C c) {
      return switch (c) {
        case Less l -> eval(l.a()) < eval(l.b());
        case And a -> test(a.a()) && test(a.b());
        case Or o -> test(o.a()) || test(o.b());
      };
    }

    void run(List<S> block) { for (S s : block) run(s); }

    void run(S s) {
      switch (s) {
        case Assign a -> x[a.v()] = eval(a.e());
        case If i -> run(test(i.c()) ? i.yes() : i.no());
        case For f -> {
          for (int i = 0; i < f.n(); i++) {
            try {
              run(f.body());
            } catch (Went went) {
              // the next turn
            } catch (Broke broke) {
              break;
            }
          }
        }
        case While w -> {
          for (int n = 0; n < eval(w.bound()) % 4; ) {
            n++;
            try {
              run(w.body());
            } catch (Went went) {
              // the next turn
            } catch (Broke broke) {
              break;
            }
          }
        }
        case Break b -> { if (test(b.c())) throw new Broke(); }
        case Continue c -> { if (test(c.c())) throw new Went(); }
        case Switch w -> run(w.cases().get(((eval(w.on()) % 3) + 3) % 3));
        case ReturnIf r -> {
          if (test(r.c())) {
            int a = eval(r.a());
            int b = eval(r.b());
            throw new Returned(a, b);
          }
        }
      }
    }

    /** The values this way gives: Optional and Writer, one; List, those of the list it ends with. */
    List<Integer> way(Program p) {
      try {
        run(p.body());
        return List.of(eval(p.result()));
      } catch (Returned returned) {
        return switch (kind) {
          case OPTIONAL -> returned.b % 3 == 0 ? null : List.of(returned.a);
          case LIST -> returned.b % 4 == 0 ? List.of() : List.of(returned.a, returned.b);
          default -> {
            log.add("w" + returned.b);
            yield List.of(returned.a);
          }
        };
      } catch (Ended ended) {
        return kind == Kind.OPTIONAL ? null : List.of();
      }
    }
  }

  /** What it means; none where it is not a program (a break a shrink left out of its loop) or has too many ways. */
  static String meaning(Program p, Kind kind) {
    try {
      return meaning0(p, kind);
    } catch (Broke | Went stray) {
      return null;
    }
  }

  static String meaning0(Program p, Kind kind) {
    switch (kind) {
      case OPTIONAL -> {
        List<Integer> one = new Meaning(kind, List.of()).way(p);
        return one == null ? "Optional.empty" : "Optional[" + one.get(0) + "]";
      }
      case WRITER -> {
        Meaning m = new Meaning(kind, List.of());
        List<Integer> one = m.way(p);
        return "Writer[value=" + one.get(0) + ", log=" + m.log + "]";
      }
      default -> {
        List<Integer> all = new ArrayList<>();
        int[] ways = {0};
        if (!ways(p, new ArrayList<>(), all, ways)) return null;
        return all.toString();
      }
    }
  }

  /** Every way of a List program, the first option first: false where there are too many. */
  static boolean ways(Program p, List<Integer> choices, List<Integer> all, int[] ways) {
    if (++ways[0] > MOST_WAYS) return false;
    try {
      all.addAll(new Meaning(Kind.LIST, choices).way(p));
      return true;
    } catch (More more) {
      List<Integer> first = new ArrayList<>(choices);
      first.add(0);
      List<Integer> second = new ArrayList<>(choices);
      second.add(1);
      return ways(p, first, all, ways) && ways(p, second, all, ways);
    }
  }

  // ---- the test

  /** The seed these programs are made of, said where one fails: -PfuzzSeed=n makes them again. */
  static String seed() { return "seed " + Long.getLong("fuzz.seed", 20261203); }


  @Test
  void optional() throws Exception { check(Kind.OPTIONAL); }

  @Test
  void list() throws Exception { check(Kind.LIST); }

  @Test
  void writer() throws Exception { check(Kind.WRITER); }

  static void check(Kind kind) throws Exception {
    Maker maker = new Maker(Long.getLong("fuzz.seed", 20261203) * 3 + kind.ordinal());
    List<Program> programs = new ArrayList<>();
    List<String> meant = new ArrayList<>();
    while (programs.size() < PROGRAMS) {
      Program p = maker.program();
      String m = meaning(p, kind);
      if (m == null) continue;                               // too many ways to compare quickly
      programs.add(p);
      meant.add(m);
    }
    String failed = failing(programs, meant, kind);
    if (failed == null) return;
    int i = Integer.parseInt(failed.substring(0, failed.indexOf(' ')));
    if (i < 0) {                                       // the class does not compile: the first program alone
      for (int j = 0; j < programs.size() && i < 0; j++) if (fails(programs.get(j), kind)) i = j;
      if (i < 0) fail(seed() + ", " + kind + ": the programs do not compile together:\n" + failed);
    }
    String first = failing(List.of(programs.get(i)), List.of(meant.get(i)), kind);
    String why = first == null ? "" : first.contains("does not compile") ? kind(first) : "runs";
    Program small = shrink(programs.get(i), q -> {
      try {
        String again = failing(List.of(q), List.of(meaning(q, kind)), kind);
        return again != null && (why.equals("runs") ? !again.contains("does not compile") : kind(again).equals(why));
      } catch (Exception e) {
        return false;
      }
    }, kind);
    fail(seed() + ", " + kind + ": a program does not mean what it says:\n" + java(small, 0, kind) + "\n"
        + failing(List.of(small), List.of(meaning(small, kind)), kind));
  }

  /** What a failure to compile is: javac's first error, without where; or the exception javac threw. */
  static String kind(String said) {
    for (String line : said.split("\\n")) {
      int error = line.indexOf("error: ");
      if (error >= 0) return line.substring(error).replaceAll("\\d+", "#");
      if (line.startsWith("java.lang.") || line.contains("Exception:")) return line;
    }
    return said;
  }

  static boolean fails(Program p, Kind kind) {
    try {
      return failing(List.of(p), List.of(meaning(p, kind)), kind) != null;
    } catch (Exception e) {
      return true;
    }
  }

  /** The first program whose run is not what it means, as "i got meant"; none. */
  static String failing(List<Program> programs, List<String> meant, Kind kind) throws Exception {
    Path dir = Files.createTempDirectory("random-monads");
    Path out = Files.createDirectories(dir.resolve("classes"));
    String said = javac(dir, source(programs, kind), out);
    if (said != null) return (programs.size() == 1 ? 0 : -1) + " does not compile:\n" + said;
    try (URLClassLoader loader = new URLClassLoader(new URL[] {out.toUri().toURL()},
        RandomMonadsTest.class.getClassLoader())) {
      Class<?> made = loader.loadClass("fuzz.Monadic");
      for (int i = 0; i < programs.size(); i++) {
        Method p = made.getDeclaredMethod("p" + i);
        p.setAccessible(true);
        // on a stack of its own: a monad of one's own is reified, a run within a run each $ (BACKLOG.md), and the
        // tests run on 256k — what is checked here is what a program means, not the stack it takes
        String[] got = {null};
        Thread run = new Thread(null, () -> {
          try {
            got[0] = String.valueOf(p.invoke(null));
          } catch (InvocationTargetException thrown) {
            got[0] = "threw " + thrown.getCause();
          } catch (Throwable thrown) {
            got[0] = "threw " + thrown;
          }
        }, "a random monad", 64L << 20);
        run.start();
        run.join();
        if (!got[0].equals(meant.get(i))) return i + " gave " + got[0] + ", meant " + meant.get(i);
      }
    }
    return null;
  }

  static Program shrink(Program p, Predicate<Program> bad, Kind kind) {
    if (meaning(p, kind) == null) return p;
    boolean smaller = true;
    while (smaller) {
      smaller = false;
      for (Program less : less(p)) {
        if (meaning(less, kind) != null && bad.test(less)) {
          p = less;
          smaller = true;
          break;
        }
      }
    }
    return p;
  }

  static List<Program> less(Program p) {
    List<Program> out = new ArrayList<>();
    for (List<S> body : less(p.body())) out.add(new Program(body, p.result()));
    if (!(p.result() instanceof Lit)) out.add(new Program(p.body(), new Lit(0)));
    return out;
  }

  static List<List<S>> less(List<S> block) {
    List<List<S>> out = new ArrayList<>();
    for (int i = 0; i < block.size(); i++) {
      List<S> without = new ArrayList<>(block);
      without.remove(i);
      out.add(without);
    }
    for (int i = 0; i < block.size(); i++) {
      List<List<S>> inner = switch (block.get(i)) {
        case If f -> List.of(f.yes(), f.no());
        case For f -> List.of(f.body());
        case While w -> List.of(w.body());
        case Switch w -> w.cases();
        default -> List.<List<S>>of();
      };
      for (List<S> inline : inner) {
        List<S> with = new ArrayList<>(block.subList(0, i));
        with.addAll(inline);
        with.addAll(block.subList(i + 1, block.size()));
        out.add(with);
      }
    }
    return out;
  }

  static String javac(Path dir, String source, Path classes) throws Exception {
    Path file = dir.resolve("fuzz").resolve("Monadic.java");
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
    String path = System.getProperty("java.class.path");
    List<String> command = new ArrayList<>(List.of(
        Path.of(System.getProperty("java.home"), "bin", "javac").toString()));
    for (String p : List.of("api", "code", "tree", "util")) {
      command.add("-J--add-exports=jdk.compiler/com.sun.tools.javac." + p + "=ALL-UNNAMED");
    }
    command.addAll(List.of("-J-Xss4m", "-Xplugin:OkayDirect", "-processorpath",
        System.getProperty("plugin") + File.pathSeparator + path, "-cp", path, "-d", classes.toString(),
        file.toString()));
    Process javac = new ProcessBuilder(command).redirectErrorStream(true).start();
    String said = new String(javac.getInputStream().readAllBytes());
    boolean ended = javac.waitFor(5, TimeUnit.MINUTES);
    return ended && javac.exitValue() == 0 ? null : said.length() > 4000 ? said.substring(0, 4000) : said;
  }
}
