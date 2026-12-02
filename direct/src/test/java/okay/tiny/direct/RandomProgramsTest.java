package okay.tiny.direct;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import okay.tiny.Std.Final;
import okay.tiny.Std.Told;
import org.junit.jupiter.api.Test;

/**
 * Random programs, in direct style: each written once as a @Direct method — ifs, loops with break and continue,
 * switches, ?:, && and ||, try and catch, early returns, $ of a state, of a log and of a choice gone on with twice —
 * compiled with the plugin and run under all(), a state and a log; and run by a plain interpreter of the same
 * program, each way of every choice from the start. Both must give the same ways — state, log and value — or the
 * same exception. The plugin's translation is checked against what the program means, not against a rewrite.
 */
class RandomProgramsTest {
  static final int PROGRAMS = 250;
  static final int MOST_WAYS = 64;

  // ---- a program

  sealed interface E {}
  record Lit(int n) implements E {}
  record Var(int i) implements E {}
  record Bin(char op, E a, E b) implements E {}       // + - * ; % by a literal
  record Get() implements E {}                        // $(Count.state.get())
  record Pick(int a, int b) implements E {}           // $(choose(List.of(a, b)))
  record Cond(C c, E a, E b) implements E {}          // (c ? a : b)

  sealed interface C {}
  record Less(E a, E b) implements C {}
  record And(C a, C b) implements C {}
  record Or(C a, C b) implements C {}

  sealed interface S {}
  record Assign(int v, E e) implements S {}
  record Put(E e) implements S {}
  record Tell(E e) implements S {}
  record If(C c, List<S> yes, List<S> no) implements S {}
  record For(int id, int n, List<S> body) implements S {}
  record While(int id, E bound, List<S> body) implements S {}
  record Break(C c) implements S {}                   // if (c) break;
  record Continue(C c) implements S {}                // if (c) continue;
  record Switch(E on, List<List<S>> cases) implements S {}
  record Throw(C c, int k, boolean arithmetic) implements S {}   // if (c) throw new IllegalStateException("ek");
  record Try(List<S> body, int k, boolean both, List<S> handler) implements S {}   // catch (ISE [| AE] ek)
  record ReturnIf(C c, E e) implements S {}

  record Program(List<S> body, E result) {}

  // ---- making one

  static final class Maker {
    final Random random;
    int ids;
    Maker(long seed) { random = new Random(seed); }

    E expr(int depth, boolean asks) {
      int k = random.nextInt(depth <= 0 ? 3 : 8);
      return switch (k) {
        case 0 -> new Lit(random.nextInt(7) - 2);
        case 1 -> new Var(random.nextInt(3));
        case 2 -> asks ? (random.nextBoolean() ? new Get() : new Pick(random.nextInt(4), random.nextInt(4) + 4))
            : new Var(random.nextInt(3));
        case 3, 4 -> new Bin("+-*".charAt(random.nextInt(3)), expr(depth - 1, asks), expr(depth - 1, asks));
        case 5 -> new Bin('%', expr(depth - 1, asks), new Lit(2 + random.nextInt(3)));
        case 6 -> new Cond(cond(depth - 1, asks), expr(depth - 1, asks), expr(depth - 1, asks));
        default -> asks ? new Get() : new Lit(random.nextInt(5));
      };
    }

    C cond(int depth, boolean asks) {
      int k = random.nextInt(depth <= 0 ? 1 : 4);
      return switch (k) {
        case 0, 1 -> new Less(expr(depth - 1, asks), expr(depth - 1, asks));
        case 2 -> new And(cond(depth - 1, asks), cond(depth - 1, asks));
        default -> new Or(cond(depth - 1, asks), cond(depth - 1, asks));
      };
    }

    /** Statements; in a loop (and not in a switch or a try inside it) a break or continue may be one. */
    List<S> block(int depth, boolean inLoop, boolean inTry) {
      List<S> out = new ArrayList<>();
      int n = 1 + random.nextInt(3);
      for (int i = 0; i < n; i++) out.add(statement(depth, inLoop, inTry));
      return out;
    }

    S statement(int depth, boolean inLoop, boolean inTry) {
      int k = random.nextInt(depth <= 0 ? 4 : 14);
      if (inTry) {                     // a try leaves only by an exception or at its end
        return switch (k % 6) {
          case 0 -> new Put(expr(2, true));
          case 5 -> new Assign(random.nextInt(3), expr(2, true));
          case 1, 2 -> new Tell(expr(2, true));
          case 3 -> new Throw(cond(1, true), ids++, random.nextInt(3) == 0);
          default -> depth > 0 ? new If(cond(1, true), block(depth - 1, false, true), block(depth - 1, false, true))
              : new Tell(expr(1, true));
        };
      }
      return switch (k) {
        case 0, 1 -> new Assign(random.nextInt(3), expr(2, true));
        case 2 -> new Put(expr(2, true));
        case 3 -> new Tell(expr(2, true));
        case 4, 5 -> new If(cond(1, true), block(depth - 1, inLoop, false), block(depth - 1, inLoop, false));
        case 6 -> new For(ids++, 1 + random.nextInt(3), block(depth - 1, true, false));
        case 7 -> new While(ids++, expr(1, true), block(depth - 1, true, false));
        case 8 -> inLoop ? new Break(cond(1, true)) : new Tell(expr(1, true));
        case 9 -> inLoop ? new Continue(cond(1, true)) : new Assign(random.nextInt(3), expr(1, true));
        case 10 -> {
          List<List<S>> cases = new ArrayList<>();
          for (int i = 0; i < 3; i++) cases.add(block(depth - 1, false, false));
          yield new Switch(expr(1, true), cases);
        }
        case 11 -> new Throw(cond(1, true), ids++, random.nextInt(3) == 0);
        case 12 -> {
          // a catch that goes on gives a value to what the body changed: the rule of the plugin, and of the meaning
          List<S> body = block(depth - 1, false, true);
          List<S> handler = new ArrayList<>();
          for (int v : assigned(body)) handler.add(new Assign(v, new Lit(random.nextInt(9) - 4)));
          handler.addAll(block(depth - 1, false, true));
          yield new Try(body, ids++, random.nextBoolean(), handler);
        }
        default -> new ReturnIf(cond(1, true), expr(1, true));
      };
    }

    static java.util.Set<Integer> assigned(List<S> block) {
      java.util.Set<Integer> out = new java.util.TreeSet<>();
      for (S s : block) {
        switch (s) {
          case Assign a -> out.add(a.v());
          case If i -> { out.addAll(assigned(i.yes())); out.addAll(assigned(i.no())); }
          default -> { }
        }
      }
      return out;
    }

    Program program() { return new Program(block(random.nextInt(4) == 0 ? 3 : 2, false, false), expr(2, true)); }
  }

  // ---- written as Java

  static String java(E e) {
    return switch (e) {
      case Lit l -> l.n() < 0 ? "(" + l.n() + ")" : "" + l.n();
      case Var v -> "x" + v.i();
      case Bin b -> "(" + java(b.a()) + " " + b.op() + " " + java(b.b()) + ")";
      case Get g -> "$(Count.state.get())";
      case Pick p -> "$(choose(List.of(" + p.a() + ", " + p.b() + ")))";
      case Cond c -> "(" + java(c.c()) + " ? " + java(c.a()) + " : " + java(c.b()) + ")";
    };
  }

  static String java(C c) {
    return switch (c) {
      case Less l -> "(" + java(l.a()) + " < " + java(l.b()) + ")";
      case And a -> "(" + java(a.a()) + " && " + java(a.b()) + ")";
      case Or o -> "(" + java(o.a()) + " || " + java(o.b()) + ")";
    };
  }

  static void java(List<S> block, String in, StringBuilder out) {
    for (S s : block) java(s, in, out);
  }

  static void java(S s, String in, StringBuilder out) {
    switch (s) {
      case Assign a -> out.append(in).append("x").append(a.v()).append(" = ").append(java(a.e())).append(";\n");
      case Put p -> out.append(in).append("$(Count.state.put(").append(java(p.e())).append("));\n");
      case Tell t -> out.append(in).append("$(Log.emit.tell(\"t\" + ").append(java(t.e())).append("));\n");
      case If i -> {
        out.append(in).append("if ").append(java(i.c())).append(" {\n");
        java(i.yes(), in + "  ", out);
        out.append(in).append("} else {\n");
        java(i.no(), in + "  ", out);
        out.append(in).append("}\n");
      }
      case For f -> {
        out.append(in).append("for (int i").append(f.id()).append(" = 0; i").append(f.id()).append(" < ")
            .append(f.n()).append("; i").append(f.id()).append("++) {\n");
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
      case Switch w -> {
        out.append(in).append("switch (((").append(java(w.on())).append(") % 3 + 3) % 3) {\n");
        for (int i = 0; i < w.cases().size(); i++) {
          out.append(in).append("  ").append(i == w.cases().size() - 1 ? "default" : "case " + i).append(" -> {\n");
          java(w.cases().get(i), in + "    ", out);
          out.append(in).append("  }\n");
        }
        out.append(in).append("}\n");
      }
      case Throw t -> out.append(in).append("if ").append(java(t.c())).append(" throw new ")
          .append(t.arithmetic() ? "ArithmeticException" : "IllegalStateException").append("(\"e").append(t.k())
          .append("\");\n");
      case Try t -> {
        out.append(in).append("try {\n");
        java(t.body(), in + "  ", out);
        out.append(in).append("} catch (IllegalStateException").append(t.both() ? " | ArithmeticException" : "")
            .append(" e").append(t.k()).append(") {\n");
        out.append(in).append("  $(Log.emit.tell(\"c\" + e").append(t.k()).append(".getMessage()));\n");
        java(t.handler(), in + "  ", out);
        out.append(in).append("}\n");
      }
      case ReturnIf r -> out.append(in).append("if ").append(java(r.c())).append(" return pure(")
          .append(java(r.e())).append(");\n");
    }
  }

  static String java(Program p, int n) {
    StringBuilder out = new StringBuilder();
    out.append("  @Direct\n  static <R extends Count & Log & Choice> Comp<Integer, R> p").append(n).append("() {\n");
    out.append("    int x0 = 0;\n    int x1 = 1;\n    int x2 = 2;\n");
    java(p.body(), "    ", out);
    out.append("    return pure(").append(java(p.result())).append(");\n  }\n");
    return out.toString();
  }

  // ---- what it means: one way, its choices given

  static final class More extends RuntimeException {
    private static final long serialVersionUID = 1;
    More() { super(null, null, false, false); }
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
    final int value;
    Returned(int value) { super(null, null, false, false); this.value = value; }
  }

  /** A way: what it gave, or the exception it threw. */
  record Way(String gave, String threw) {}

  static final class Meaning {
    final List<Integer> choices;
    int chosen;
    final int[] x = {0, 1, 2};
    int state;
    final List<String> log = new ArrayList<>();
    Meaning(List<Integer> choices) { this.choices = choices; }

    int eval(E e) {
      return switch (e) {
        case Lit l -> l.n();
        case Var v -> x[v.i()];
        case Bin b -> {
          int a = eval(b.a());
          int c = eval(b.b());
          yield switch (b.op()) {
            case '+' -> a + c;
            case '-' -> a - c;
            case '*' -> a * c;
            default -> a % c;
          };
        }
        case Get g -> state;
        case Pick p -> {
          if (chosen == choices.size()) throw new More();
          yield choices.get(chosen++) == 0 ? p.a() : p.b();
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
        case Put p -> state = eval(p.e());
        case Tell t -> log.add("t" + eval(t.e()));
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
        case Throw t -> {
          if (test(t.c())) {
            throw t.arithmetic() ? new ArithmeticException("e" + t.k()) : new IllegalStateException("e" + t.k());
          }
        }
        case Try t -> {
          try {
            run(t.body());
          } catch (IllegalStateException | ArithmeticException e) {
            if (e instanceof ArithmeticException && !t.both()) throw e;
            log.add("c" + e.getMessage());
            run(t.handler());
          }
        }
        case ReturnIf r -> { if (test(r.c())) throw new Returned(eval(r.e())); }
      }
    }

    Way way(Program p) {
      try {
        int value;
        try {
          run(p.body());
          value = eval(p.result());
        } catch (Returned returned) {
          value = returned.value;
        }
        return new Way(state + " " + log + " " + value, null);
      } catch (IllegalStateException | ArithmeticException thrown) {
        return new Way(null, thrown.getClass().getSimpleName() + " " + thrown.getMessage());
      }
    }
  }

  /** Every way, in the order all() goes: the first option of a choice first, each way from the start. */
  static void ways(Program p, List<Integer> choices, List<Way> out) {
    if (out.size() > MOST_WAYS) return;
    try {
      out.add(new Meaning(choices).way(p));
    } catch (More more) {
      List<Integer> first = new ArrayList<>(choices);
      first.add(0);
      ways(p, first, out);
      List<Integer> second = new ArrayList<>(choices);
      second.add(1);
      ways(p, second, out);
    }
  }

  /** What run(all, state, log) gives: the ways, or the exception of the first way that threw. */
  static String expected(List<Way> ways) {
    List<String> gave = new ArrayList<>();
    for (Way way : ways) {
      if (way.threw() != null) return "threw " + way.threw();
      gave.add(way.gave());
    }
    return gave.toString();
  }

  // ---- the test

  @Test
  void randomProgramsMeanWhatTheySay() throws Exception {
    List<Program> programs = new ArrayList<>();
    List<String> meant = new ArrayList<>();
    Maker maker = new Maker(Long.getLong("fuzz.seed", 20261202));
    while (programs.size() < PROGRAMS) {
      Program p = maker.program();
      List<Way> ways = new ArrayList<>();
      ways(p, new ArrayList<>(), ways);
      if (ways.size() > MOST_WAYS) continue;                  // too many ways to compare quickly
      programs.add(p);
      meant.add(expected(ways));
    }
    Path dir = Files.createTempDirectory("random-programs");
    Path out = Files.createDirectories(dir.resolve("classes"));
    String said = javac(dir, source(programs, -1), out);
    if (said != null) {
      for (int i = 0; i < programs.size(); i++) {         // the first program that does not compile, made small
        String why = alone(programs.get(i));
        if (why != null) {
          String kind = kind(why);                         // made small, failing the same way
          Program small = shrink(programs.get(i), p -> {
            String again = alone(p);
            return again != null && kind(again).equals(kind);
          });
          fail("a program does not compile:\n" + alone(small) + "\n" + java(small, 0));
        }
      }
      fail("the random programs do not compile together:\n" + said);
    }
    try (URLClassLoader loader = new URLClassLoader(new URL[] {out.toUri().toURL()}, getClass().getClassLoader())) {
      Method run = loader.loadClass("fuzz.Programs").getMethod("run", int.class);
      for (int i = 0; i < programs.size(); i++) {
        String got;
        try {
          got = gave(run.invoke(null, i));
        } catch (InvocationTargetException thrown) {
          got = threw(thrown.getCause());
        }
        if (!meant.get(i).equals(got)) {
          Program small = shrink(programs.get(i), p -> !meaning(p).equals(running(p)));
          fail("a program does not mean what it says:\n" + java(small, 0) + "\nmeant: " + meaning(small)
              + "\ngave:  " + running(small));
        }
      }
    }
  }

  // ---- made small: a program still bad, with less in it

  /** What a failure to compile is: javac's first error, without where; or the exception javac threw. */
  static String kind(String said) {
    for (String line : said.split("\\n")) {
      int error = line.indexOf("error: ");
      if (error >= 0) return line.substring(error).replaceAll("\\d+", "#");
      if (line.startsWith("java.lang.") || line.contains("Exception:")) return line;
    }
    return said;
  }

  static String meaning(Program p) {
    List<Way> ways = new ArrayList<>();
    ways(p, new ArrayList<>(), ways);
    return expected(ways);
  }

  /** What javac says of it alone: none where it compiles. */
  static String alone(Program p) {
    try {
      return javac(Files.createTempDirectory("random-program"), source(List.of(p), -1), null);
    } catch (Exception e) {
      return e.toString();
    }
  }

  /** What it gives compiled and run alone. */
  static String running(Program p) {
    try {
      Path dir = Files.createTempDirectory("random-program");
      Path out = Files.createDirectories(dir.resolve("classes"));
      String said = javac(dir, source(List.of(p), -1), out);
      if (said != null) return "does not compile: " + said;
      try (URLClassLoader loader = new URLClassLoader(new URL[] {out.toUri().toURL()},
          RandomProgramsTest.class.getClassLoader())) {
        try {
          return gave(loader.loadClass("fuzz.Programs").getMethod("run", int.class).invoke(null, 0));
        } catch (InvocationTargetException thrown) {
          return threw(thrown.getCause());
        }
      }
    } catch (Exception e) {
      return e.toString();
    }
  }

  static Program shrink(Program p, java.util.function.Predicate<Program> bad) {
    boolean smaller = true;
    while (smaller) {
      smaller = false;
      for (Program less : less(p)) {
        if (bad.test(less)) {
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
      for (List<S> inline : inner(block.get(i))) {            // a statement put as what is inside it
        List<S> with = new ArrayList<>(block.subList(0, i));
        with.addAll(inline);
        with.addAll(block.subList(i + 1, block.size()));
        out.add(with);
      }
      for (S smaller : less(block.get(i))) {
        List<S> with = new ArrayList<>(block);
        with.set(i, smaller);
        out.add(with);
      }
    }
    return out;
  }

  static List<List<S>> inner(S s) {
    return switch (s) {
      case If i -> List.of(i.yes(), i.no());
      case For f -> List.of(f.body());
      case While w -> List.of(w.body());
      case Switch w -> w.cases();
      case Try t -> List.of(t.body(), t.handler());
      default -> List.of();
    };
  }

  static final C TRUE = new Less(new Lit(0), new Lit(1));

  static List<S> less(S s) {
    List<S> out = new ArrayList<>();
    switch (s) {
      case Assign a -> { if (!(a.e() instanceof Lit)) out.add(new Assign(a.v(), new Lit(1))); }
      case Put p -> { if (!(p.e() instanceof Lit)) out.add(new Put(new Lit(1))); }
      case Tell t -> { if (!(t.e() instanceof Lit)) out.add(new Tell(new Lit(1))); }
      case If i -> {
        if (!i.c().equals(TRUE)) out.add(new If(TRUE, i.yes(), i.no()));
        for (List<S> yes : less(i.yes())) out.add(new If(i.c(), yes, i.no()));
        for (List<S> no : less(i.no())) out.add(new If(i.c(), i.yes(), no));
      }
      case For f -> {
        if (f.n() > 1) out.add(new For(f.id(), 1, f.body()));
        for (List<S> body : less(f.body())) out.add(new For(f.id(), f.n(), body));
      }
      case While w -> {
        if (!(w.bound() instanceof Lit)) out.add(new While(w.id(), new Lit(2), w.body()));
        for (List<S> body : less(w.body())) out.add(new While(w.id(), w.bound(), body));
      }
      case Break b -> { if (!b.c().equals(TRUE)) out.add(new Break(TRUE)); }
      case Continue c -> { if (!c.c().equals(TRUE)) out.add(new Continue(TRUE)); }
      case Switch w -> {
        if (!(w.on() instanceof Lit)) out.add(new Switch(new Lit(0), w.cases()));
        for (int k = 0; k < w.cases().size(); k++) {
          for (List<S> one : less(w.cases().get(k))) {
            List<List<S>> cases = new ArrayList<>(w.cases());
            cases.set(k, one);
            out.add(new Switch(w.on(), cases));
          }
        }
      }
      case Throw t -> { if (!t.c().equals(TRUE)) out.add(new Throw(TRUE, t.k(), t.arithmetic())); }
      case Try t -> {
        for (List<S> body : less(t.body())) out.add(new Try(body, t.k(), t.both(), t.handler()));
        for (List<S> handler : less(t.handler())) out.add(new Try(t.body(), t.k(), t.both(), handler));
      }
      case ReturnIf r -> {
        if (!r.c().equals(TRUE)) out.add(new ReturnIf(TRUE, r.e()));
        if (!(r.e() instanceof Lit)) out.add(new ReturnIf(r.c(), new Lit(1)));
      }
    }
    return out;
  }

  /** The class of the programs — of one of them, `only`, where it is not -1 — as Java. */
  static String source(List<Program> programs, int only) {
    StringBuilder source = new StringBuilder();
    source.append("package fuzz;\n\n")
        .append("import static okay.tiny.Fx.*;\nimport static okay.tiny.Std.*;\n")
        .append("import static okay.tiny.direct.Do.$;\n\n")
        .append("import java.util.List;\nimport okay.tiny.Fx;\nimport okay.tiny.direct.Direct;\n\n")
        .append("public class Programs {\n")
        .append("  interface Count { State<Integer, Count> state = State.of(Count.class); }\n")
        .append("  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }\n\n")
        .append("  public static Object run(int n) {\n    return switch (n) {\n");
    for (int i = 0; i < programs.size(); i++) {
      if (only != -1 && only != i) continue;
      source.append("      case ").append(i).append(" -> Fx.run(Fx.<List<Final<Integer, Told<String, Integer>>>>top()")
          .append(".handler(all()).handler(Count.state.from(0)).handler(Log.emit.told()).handle(p").append(i)
          .append("()));\n");
    }
    source.append("      default -> throw new IllegalArgumentException();\n    };\n  }\n\n");
    for (int i = 0; i < programs.size(); i++) {
      if (only == -1 || only == i) source.append(java(programs.get(i), i)).append("\n");
    }
    return source.append("}\n").toString();
  }

  /** Compiled with the plugin, by a javac of its own: none, or what javac said. */
  static String javac(Path dir, String source, Path out) throws Exception {
    Path file = dir.resolve("fuzz").resolve("Programs.java");
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
    Path classes = out != null ? out : Files.createDirectories(dir.resolve("classes"));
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

  static String threw(Throwable thrown) {
    return "threw " + thrown.getClass().getSimpleName() + " " + thrown.getMessage();
  }

  @SuppressWarnings("unchecked")
  static String gave(Object result) {
    List<String> gave = new ArrayList<>();
    for (Final<Integer, Told<String, Integer>> way : (List<Final<Integer, Told<String, Integer>>>) result) {
      gave.add(way.state() + " " + way.value().items() + " " + way.value().value());
    }
    return gave.toString();
  }
}
