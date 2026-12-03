package okay.tiny.direct;

import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * Random methods that give a Control, in direct style, compiled with the plugin, run, and compared with an
 * interpreter of what they mean — written with continuations, a state threaded through every way. Two families:
 * WAYS, where a shift goes on with the rest twice (the answers joined) or leaves it, with a state of the row, ifs,
 * loops with break and continue, early returns; HOLES, where holes at the top change the answer type, and loops and
 * ifs of the state around them. Only programs the plugin takes are made: a shift in a loop only where the answer
 * type there is the method's as written (no $ of a Control before it), no hole in a loop or a branch.
 */
class RandomControlTest {
  static final int PROGRAMS = 100;
  static final int[] FILLS = {7, 11, 13};

  enum Family { WAYS, HOLES }

  // ---- a program

  sealed interface E {}
  record Lit(int n) implements E {}
  record Var(int i) implements E {}
  record Bin(char op, E a, E b) implements E {}
  record Get() implements E {}                                  // $(Count.state.get())

  record Less(E a, E b) {}                                       // conditions ask nothing: && and || of a $ are refused

  sealed interface S {}
  record Assign(int v, E e) implements S {}
  record Put(E e) implements S {}                                // $(Count.state.put(e));
  record Twice(int v, E a, E b) implements S {}                  // xv = $(twice(a, b));
  record Leave(Less c, int v, E e) implements S {}               // if (c) { xv = $(leave(e)); }
  record Hole(int v) implements S {}                             // xv = $(hole());
  record If(Less c, List<S> yes, List<S> no) implements S {}
  record For(int id, int n, List<S> body) implements S {}
  record While(int id, E bound, List<S> body) implements S {}
  record Break(Less c) implements S {}
  record Continue(Less c) implements S {}
  record ReturnIf(Less c, E e) implements S {}

  record Program(Family family, List<S> body, E result) {
    int holes() {
      int n = 0;
      for (S s : body) if (s instanceof Hole) n++;
      return n;
    }
  }

  static final class Maker {
    final Random random;
    int ids;
    boolean shifted;                                // a shift was written before: a loop after it is generic
    int holes;
    Family family;
    Maker(long seed) { random = new Random(seed); }

    E expr(int depth) {
      return switch (random.nextInt(depth <= 0 ? 2 : 6)) {
        case 0 -> new Lit(random.nextInt(7) - 2);
        case 1 -> new Var(random.nextInt(3));
        case 2 -> new Get();
        case 3 -> new Bin("+-*".charAt(random.nextInt(3)), expr(depth - 1), expr(depth - 1));
        default -> new Var(random.nextInt(3));
      };
    }

    E plain(int depth) {                            // no $: what a condition holds
      return random.nextBoolean() || depth <= 0 ? (random.nextBoolean() ? new Lit(random.nextInt(7) - 2)
          : new Var(random.nextInt(3))) : new Bin("+-*".charAt(random.nextInt(3)), plain(depth - 1), plain(depth - 1));
    }

    Less cond() { return new Less(plain(1), plain(1)); }

    List<S> block(int depth, boolean inLoop, boolean top) {
      List<S> out = new ArrayList<>();
      int n = 1 + random.nextInt(3);
      for (int i = 0; i < n; i++) out.add(statement(depth, inLoop, top));
      return out;
    }

    S statement(int depth, boolean inLoop, boolean top) {
      int pick = random.nextInt(depth <= 0 ? 4 : 12);
      switch (pick) {
        case 0, 1 -> { return new Assign(random.nextInt(3), expr(2)); }
        case 2 -> { return new Put(expr(1)); }
        case 3 -> {
          if (family == Family.HOLES) {
            if (top && holes < FILLS.length && random.nextInt(3) == 0) {
              holes++;
              return new Hole(random.nextInt(3));
            }
            return new Assign(random.nextInt(3), expr(1));
          }
          if (inLoop && shifted) return new Put(expr(1));     // a loop after a shift: none in it
          shifted = true;
          return random.nextInt(3) == 0 ? new Leave(cond(), random.nextInt(3), expr(1))
              : new Twice(random.nextInt(3), expr(1), expr(1));
        }
        case 4, 5 -> {
          return new If(cond(), block(depth - 1, inLoop, false), block(depth - 1, inLoop, false));
        }
        case 6 -> {
          List<S> body = loopBody(depth);
          return new For(ids++, 1 + random.nextInt(3), body);
        }
        case 7 -> {
          E bound = expr(1);
          List<S> body = loopBody(depth);
          return new While(ids++, bound, body);
        }
        case 8 -> { return inLoop ? new Break(cond()) : new Put(expr(1)); }
        case 9 -> { return inLoop ? new Continue(cond()) : new Assign(random.nextInt(3), expr(1)); }
        case 10 -> {
          return !inLoop && family == Family.WAYS ? new ReturnIf(cond(), expr(1)) : new Put(expr(1));
        }
        default -> { return new Assign(random.nextInt(3), expr(1)); }
      }
    }

    List<S> loopBody(int depth) { return block(depth - 1, true, false); }

    Program program(Family family) {
      this.family = family;
      shifted = false;
      holes = 0;
      List<S> body = block(random.nextInt(4) == 0 ? 3 : 2, false, true);
      if (family == Family.HOLES) {                 // one to three holes, at places of the top of their own
        body = new ArrayList<>(body);
        for (int n = 1 + random.nextInt(FILLS.length); holes < n; holes++) {
          body.add(random.nextInt(body.size() + 1), new Hole(random.nextInt(3)));
        }
      }
      return new Program(family, body, expr(1));
    }
  }

  // ---- as Java

  static String java(E e) {
    return switch (e) {
      case Lit l -> l.n() < 0 ? "(" + l.n() + ")" : "" + l.n();
      case Var v -> "x" + v.i();
      case Bin b -> "(" + java(b.a()) + " " + b.op() + " " + java(b.b()) + ")";
      case Get g -> "$(Count.state.get())";
    };
  }

  static String java(Less c) { return "(" + java(c.a()) + " < " + java(c.b()) + ")"; }

  static void java(List<S> block, String in, StringBuilder out) {
    for (S s : block) java(s, in, out);
  }

  static void java(S s, String in, StringBuilder out) {
    switch (s) {
      case Assign a -> out.append(in).append("x").append(a.v()).append(" = ").append(java(a.e())).append(";\n");
      case Put p -> out.append(in).append("$(Count.state.put(").append(java(p.e())).append("));\n");
      case Twice t -> out.append(in).append("x").append(t.v()).append(" = $(twice(").append(java(t.a()))
          .append(", ").append(java(t.b())).append("));\n");
      case Leave l -> out.append(in).append("if ").append(java(l.c())).append(" {\n").append(in).append("  x")
          .append(l.v()).append(" = $(leave(").append(java(l.e())).append("));\n").append(in).append("}\n");
      case Hole h -> out.append(in).append("x").append(h.v()).append(" = $(hole());\n");
      case If i -> {
        out.append(in).append("if ").append(java(i.c())).append(" {\n");
        java(i.yes(), in + "  ", out);
        out.append(in).append("} else {\n");
        java(i.no(), in + "  ", out);
        out.append(in).append("}\n");
      }
      case For f -> {
        String i = "i" + f.id();
        out.append(in).append("for (int ").append(i).append(" = 0; ").append(i).append(" < ").append(f.n())
            .append("; ").append(i).append("++) {\n");
        java(f.body(), in + "  ", out);
        out.append(in).append("}\n");
      }
      case While w -> {
        String n = "w" + w.id();
        out.append(in).append("int ").append(n).append(" = 0;\n");
        out.append(in).append("while (").append(n).append(" < (").append(java(w.bound())).append(") % 4) {\n");
        out.append(in).append("  ").append(n).append("++;\n");
        java(w.body(), in + "  ", out);
        out.append(in).append("}\n");
      }
      case Break b -> out.append(in).append("if ").append(java(b.c())).append(" break;\n");
      case Continue c -> out.append(in).append("if ").append(java(c.c())).append(" continue;\n");
      case ReturnIf r -> out.append(in).append("if ").append(java(r.c())).append(" return Control.pure(\"\" + ")
          .append(java(r.e())).append(");\n");
    }
  }

  /** The type of the answer: String under as many holes as the program has. */
  static String answer(int holes) {
    String type = "String";
    for (int i = 0; i < holes; i++) type = "Hole<Integer, " + type + ", Count>";
    return type;
  }

  static String java(Program p, int n) {
    StringBuilder out = new StringBuilder();
    out.append("  @Direct\n  static Control<String, String, ").append(answer(p.holes())).append(", Count> p")
        .append(n).append("() {\n");
    out.append("    int x0 = 0;\n    int x1 = 1;\n    int x2 = 2;\n");
    java(p.body(), "    ", out);
    out.append("    return Control.pure(\"\" + ").append(java(p.result())).append(");\n  }\n\n");
    out.append("  static String r").append(n).append("() {\n    return String.valueOf(run(Has.<Final<Integer, String>>")
        .append("top().then(p -> count(p, Count.state.from(5))).handle(Control.reset(p").append(n).append("())");
    for (int i = 0; i < p.holes(); i++) out.append(".flatMap(f -> f.fill(").append(FILLS[i]).append("))");
    out.append(")));\n  }\n");
    return out.toString();
  }

  static String source(List<Program> programs) {
    StringBuilder out = new StringBuilder("""
        package fuzz;

        import static okay.tiny.Fx.*;
        import static okay.tiny.direct.Do.$;

        import okay.tiny.Control;
        import okay.tiny.Control.Hole;
        import okay.tiny.Fx;
        import okay.tiny.Has;
        import okay.tiny.Std.Final;
        import okay.tiny.Std.State;
        import okay.tiny.direct.Direct;

        public class Monadic {
          interface Count { State<Integer, Count> state = State.of(Count.class); }

          @SuppressWarnings("unchecked")
          static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
              Handler<Count, X, A, ? super M> h) {
            return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
          }

          static <R> Control<Integer, String, String, R> twice(int a, int b) {
            return Control.shift(k -> k.apply(a).flatMap(r -> k.apply(b).map(t -> r + "|" + t)));
          }

          static <R> Control<Integer, String, String, R> leave(int e) {
            return Control.shift(k -> pure("L" + e));
          }

          static <I, R> Control<Integer, I, Hole<Integer, I, R>, R> hole() { return Control.hole(x -> x); }

        """);
    for (int i = 0; i < programs.size(); i++) out.append(java(programs.get(i), i)).append("\n");
    return out.append("}\n").toString();
  }

  // ---- what it means: continuations, the state threaded through every way

  record Answer(String value, int state) {}

  interface Next { Answer go(int[] x, int s); }

  static final class Stray extends RuntimeException {        // a break a shrink left out of its loop
    private static final long serialVersionUID = 1;
    Stray() { super(null, null, false, false); }
  }

  static final class Meaning {
    final Program program;
    int filled;                                     // holes filled so far, in the order they are reached
    Meaning(Program program) { this.program = program; }

    int eval(E e, int[] x, int s) {
      return switch (e) {
        case Lit l -> l.n();
        case Var v -> x[v.i()];
        case Get g -> s;
        case Bin b -> {
          int p = eval(b.a(), x, s);
          int q = eval(b.b(), x, s);
          yield switch (b.op()) {
            case '+' -> p + q;
            case '-' -> p - q;
            default -> p * q;
          };
        }
      };
    }

    boolean test(Less c, int[] x, int s) { return eval(c.a(), x, s) < eval(c.b(), x, s); }

    static int[] with(int[] x, int v, int value) {
      int[] y = x.clone();
      y[v] = value;
      return y;
    }

    Answer block(List<S> b, int i, int[] x, int s, Next done, Next broke, Next went) {
      if (i == b.size()) return done.go(x, s);
      Next rest = (y, t) -> block(b, i + 1, y, t, done, broke, went);
      return switch (b.get(i)) {
        case Assign a -> rest.go(with(x, a.v(), eval(a.e(), x, s)), s);
        case Put p -> rest.go(x, eval(p.e(), x, s));
        case Twice t -> {
          int a = eval(t.a(), x, s);
          int c = eval(t.b(), x, s);
          Answer first = rest.go(with(x, t.v(), a), s);
          Answer second = rest.go(with(x, t.v(), c), first.state());
          yield new Answer(first.value() + "|" + second.value(), second.state());
        }
        case Leave l -> test(l.c(), x, s) ? new Answer("L" + eval(l.e(), x, s), s) : rest.go(x, s);
        case Hole h -> rest.go(with(x, h.v(), FILLS[filled++]), s);
        case If f -> block(test(f.c(), x, s) ? f.yes() : f.no(), 0, x, s, rest, broke, went);
        case For f -> turn(f, 0, x, s, rest);
        case While w -> whileTurn(w, 0, x, s, rest);
        case Break k -> {
          if (!test(k.c(), x, s)) yield rest.go(x, s);
          if (broke == null) throw new Stray();
          yield broke.go(x, s);
        }
        case Continue k -> {
          if (!test(k.c(), x, s)) yield rest.go(x, s);
          if (went == null) throw new Stray();
          yield went.go(x, s);
        }
        case ReturnIf r -> test(r.c(), x, s) ? new Answer("" + eval(r.e(), x, s), s) : rest.go(x, s);
      };
    }

    Answer turn(For f, int j, int[] x, int s, Next after) {
      if (j >= f.n()) return after.go(x, s);
      Next next = (y, t) -> turn(f, j + 1, y, t, after);
      return block(f.body(), 0, x, s, next, after, next);
    }

    Answer whileTurn(While w, int n, int[] x, int s, Next after) {
      if (!(n < eval(w.bound(), x, s) % 4)) return after.go(x, s);
      Next next = (y, t) -> whileTurn(w, n + 1, y, t, after);
      return block(w.body(), 0, x, s, next, after, next);
    }

    String meaning() {
      Answer a = block(program.body(), 0, new int[] {0, 1, 2}, 5,
          (x, s) -> new Answer("" + eval(program.result(), x, s), s), null, null);
      return "Final[state=" + a.state() + ", value=" + a.value() + "]";
    }
  }

  static String meaning(Program p) {
    try {
      return new Meaning(p).meaning();
    } catch (Stray stray) {
      return null;
    }
  }

  // ---- the test

  static long seedOf() { return Long.getLong("fuzz.seed", 20261203); }

  static String seed() { return "seed " + seedOf(); }

  @Test
  void ways() throws Exception { check(Family.WAYS); }

  @Test
  void holes() throws Exception { check(Family.HOLES); }

  static void check(Family family) throws Exception {
    Maker maker = new Maker(seedOf() * 5 + family.ordinal());
    List<Program> programs = new ArrayList<>();
    List<String> meant = new ArrayList<>();
    while (programs.size() < PROGRAMS) {
      Program p = maker.program(family);
      String m = meaning(p);
      if (m == null || m.length() > 2000) continue;          // too many ways to read
      programs.add(p);
      meant.add(m);
    }
    String failed = failing(programs, meant);
    if (failed == null) return;
    int i = Integer.parseInt(failed.substring(0, failed.indexOf(' ')));
    if (i < 0) {                                       // the class does not compile: the first program alone
      for (int j = 0; j < programs.size() && i < 0; j++) if (fails(programs.get(j))) i = j;
      if (i < 0) fail(seed() + ", " + family + ": the programs do not compile together:\n" + failed);
    }
    String first = failing(List.of(programs.get(i)), List.of(meant.get(i)));
    String why = first == null ? "" : first.contains("does not compile")
        ? RandomMonadsTest.kind(first) : "runs";
    Program small = shrink(programs.get(i), q -> {
      try {
        String again = failing(List.of(q), List.of(meaning(q)));
        return again != null && (why.equals("runs") ? !again.contains("does not compile")
            : RandomMonadsTest.kind(again).equals(why));
      } catch (Exception e) {
        return false;
      }
    });
    fail(seed() + ", " + family + ": a program does not mean what it says:\n" + java(small, 0) + "\n"
        + failing(List.of(small), List.of(meaning(small))));
  }

  static boolean fails(Program p) {
    try {
      return failing(List.of(p), List.of(meaning(p))) != null;
    } catch (Exception e) {
      return true;
    }
  }

  /** The first program whose run is not what it means, as "i gave .., meant .."; none. */
  static String failing(List<Program> programs, List<String> meant) throws Exception {
    Path dir = Files.createTempDirectory("random-control");
    Path out = Files.createDirectories(dir.resolve("classes"));
    String said = javac(dir, source(programs), out);
    if (said != null) return (programs.size() == 1 ? 0 : -1) + " does not compile:\n" + said;
    try (URLClassLoader loader = new URLClassLoader(new URL[] {out.toUri().toURL()},
        RandomControlTest.class.getClassLoader())) {
      Class<?> made = loader.loadClass("fuzz.Monadic");
      for (int i = 0; i < programs.size(); i++) {
        Method r = made.getDeclaredMethod("r" + i);
        r.setAccessible(true);
        String got;
        try {
          got = String.valueOf(r.invoke(null));
        } catch (InvocationTargetException thrown) {
          got = "threw " + thrown.getCause();
        }
        if (!got.equals(meant.get(i))) return i + " gave " + got + ", meant " + meant.get(i);
      }
    }
    return null;
  }

  /** javac with the plugin, in a process of its own: RandomMonadsTest's, which compiles fuzz.Monadic. */
  static String javac(Path dir, String source, Path classes) throws Exception {
    return RandomMonadsTest.javac(dir, source, classes);
  }

  static Program shrink(Program p, Predicate<Program> bad) {
    if (meaning(p) == null) return p;
    boolean smaller = true;
    while (smaller) {
      smaller = false;
      for (Program less : less(p)) {
        if (less.holes() == p.holes() && meaning(less) != null && bad.test(less)) {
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
    for (List<S> body : less(p.body())) out.add(new Program(p.family(), body, p.result()));
    if (!(p.result() instanceof Lit)) out.add(new Program(p.family(), p.body(), new Lit(0)));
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
}
