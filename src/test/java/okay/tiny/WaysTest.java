package okay.tiny;

import static okay.tiny.Fx.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * One program written in many ways. A random program — states, failures, choices, closings, exceptions, one in
 * another — is written several times over, each time choosing at random among ways that mean the same: map or
 * flatMap, a call put off or not, a clause that answers, that goes on with its rest, that goes on and does something
 * after, that keeps the rest; a loop of Std's or one by hand. The ways take the machine by different roads —
 * answered in place, the rest taken off and put back, the rest kept — and must give the same value or the same
 * exception, and the same notes in the same order. And where no rest is gone on with twice, whatever was opened
 * is closed once, the last opened first.
 */
class WaysTest {
  sealed interface St {
    record Get() implements St, Op<Integer, St> {}
    record Put(int state) implements St, Op<Integer, St> {}
  }
  sealed interface Ch { record Pick(int one, int other) implements Ch, Op<Integer, Ch> {} }
  sealed interface Fl { record Miss() implements Fl, Op<Integer, Fl> {} }

  sealed interface T {}
  record Lit(int n) implements T {}
  record Note(int id) implements T {}
  record Get() implements T {}
  record Put(int n) implements T {}
  record Pick(int one, int other) implements T {}
  record Miss() implements T {}
  record Boom() implements T {}
  record Seq(T first, T then) implements T {}
  record Add(T one, T other) implements T {}
  record State(int from, T body) implements T {}
  record Try(T body) implements T {}
  record One(T body) implements T {}
  record All(T body) implements T {}
  record Ens(int id, boolean fails, T body) implements T {}
  /** The body n times, and the sum of what it gave: a loop of Std's, or one by hand. */
  record Sum(int times, T body) implements T {}
  /** The body n times, for what it does: forEach, or a loop by hand. */
  record Each(int times, T body) implements T {}

  /** A program whose every operation has a handler around it. */
  static T gen(Random r, int depth, boolean state, boolean choice, boolean failure, int[] ids) {
    if (depth <= 0 || r.nextInt(5) == 0) {
      List<T> leaves = new ArrayList<>(List.of(new Lit(r.nextInt(5)), new Note(ids[0]++)));
      if (state) { leaves.add(new Get()); leaves.add(new Put(r.nextInt(5))); }
      if (choice) leaves.add(new Pick(r.nextInt(5), r.nextInt(5)));
      if (failure) leaves.add(new Miss());
      if (r.nextInt(12) == 0) leaves.add(new Boom());
      return leaves.get(r.nextInt(leaves.size()));
    }
    return switch (r.nextInt(11)) {
      case 0, 1 -> new Seq(gen(r, depth - 1, state, choice, failure, ids),
          gen(r, depth - 1, state, choice, failure, ids));
      case 2 -> new Add(gen(r, depth - 1, state, choice, failure, ids),
          gen(r, depth - 1, state, choice, failure, ids));
      case 3 -> new State(r.nextInt(5), gen(r, depth - 1, true, choice, failure, ids));
      case 4 -> new Try(gen(r, depth - 1, state, choice, true, ids));
      case 5 -> new One(gen(r, depth - 1, state, true, failure, ids));
      case 6 -> new All(gen(r, depth - 1, state, true, failure, ids));
      case 7 -> new Sum(r.nextInt(3), gen(r, depth - 1, state, choice, failure, ids));
      case 8 -> new Each(r.nextInt(3), gen(r, depth - 1, state, choice, failure, ids));
      default -> new Ens(ids[0]++, r.nextInt(6) == 0, gen(r, depth - 1, state, choice, failure, ids));
    };
  }

  static boolean twice(T t) {
    return switch (t) {
      case All all -> true;
      case Seq seq -> twice(seq.first) || twice(seq.then);
      case Add add -> twice(add.one) || twice(add.other);
      case State state -> twice(state.body);
      case Try tried -> twice(tried.body);
      case One one -> twice(one.body);
      case Ens ens -> twice(ens.body);
      case Sum sum -> twice(sum.body);
      case Each each -> twice(each.body);
      default -> false;
    };
  }

  /** The rows are not javac's here: a program of any row is taken for one of none, as nothing of a row is in it. */
  @SuppressWarnings("unchecked")
  static <A> Comp<A, Object> any(Comp<A, ?> program) { return (Comp<A, Object>) program; }

  /** One writing of a program: `way` chooses among those that mean the same. */
  record Writing(Random way, List<String> notes) {
    Comp<Integer, Object> asked(Comp<Integer, Object> asks) {
      return switch (way.nextInt(4)) {
        case 0 -> asks;
        case 1 -> asks.map(x -> x);
        case 2 -> asks.flatMap(Fx::pure);
        default -> pure(0).flatMap(none -> asks);
      };
    }

    Comp<Integer, Object> of(T t) {
      return switch (t) {
        case Lit lit -> switch (way.nextInt(3)) {
          case 0 -> pure(lit.n);
          case 1 -> defer(() -> pure(lit.n));
          default -> pure(lit.n).map(x -> x);
        };
        case Note note -> defer(() -> {
          notes.add("note " + note.id);
          return pure(note.id);
        });
        case Get get -> asked(any(perform(new St.Get())));
        case Put put -> asked(any(perform(new St.Put(put.n))));
        case Pick pick -> asked(any(perform(new Ch.Pick(pick.one, pick.other))));
        case Miss miss -> asked(any(perform(new Fl.Miss())));
        case Boom boom -> way.nextBoolean()
            ? defer(() -> { throw new IllegalStateException("boom"); })
            : pure(0).map(x -> { throw new IllegalStateException("boom"); });
        case Seq seq -> {
          Comp<Integer, Object> first = of(seq.first), then = of(seq.then);
          // an exception next may be thrown by the function itself, with no node of its own
          if (seq.then instanceof Boom && way.nextBoolean()) {
            yield first.flatMap(x -> { throw new IllegalStateException("boom"); });
          }
          yield way.nextBoolean() ? first.flatMap(x -> then) : first.flatMap(x -> defer(() -> then));
        }
        case Add add -> {
          Comp<Integer, Object> one = of(add.one), other = of(add.other);
          yield way.nextBoolean() ? one.flatMap(x -> other.map(y -> x + y))
              : one.flatMap(x -> other.flatMap(y -> pure(x + y)));
        }
        case State state -> Fx.<Object, Integer>row().handler(state(state.from, way.nextInt(4))).handle(of(state.body));
        case Try tried -> Fx.<Object, Integer>row().handler(trying(way.nextInt(3))).handle(of(tried.body));
        case One one -> Fx.<Object, Integer>row().handler(first(way.nextInt(4))).handle(of(one.body));
        case All all -> Fx.<Object, Integer>row().handler(both(way.nextBoolean())).handle(of(all.body));
        case Sum sum -> summed(way, sum.times, of(sum.body));
        case Each each -> each(way, each.times, of(each.body));
        case Ens ens -> defer(() -> {
          notes.add("open " + ens.id);
          return ensuring(of(ens.body), () -> {
            notes.add("close " + ens.id);
            if (ens.fails) throw new IllegalStateException("close " + ens.id);
          });
        });
      };
    }
  }

  record Turn(int at, int sum) {}

  static List<Integer> upTo(int n) {
    List<Integer> items = new ArrayList<>();
    for (int i = 0; i < n; i++) items.add(i);
    return items;
  }

  static Comp<Integer, Object> byHand(int left, int sum, Comp<Integer, Object> body) {
    return left == 0 ? pure(sum) : body.flatMap(v -> byHand(left - 1, sum + v, body));
  }

  static Comp<Integer, Object> byHand(int left, Comp<Integer, Object> body) {
    return left == 0 ? pure(0) : body.flatMap(v -> byHand(left - 1, body));
  }

  static Comp<Integer, Object> summed(Random way, int n, Comp<Integer, Object> body) {
    return switch (way.nextInt(4)) {
      case 0 -> Std.fold(upTo(n), 0, (sum, i) -> body.map(v -> sum + v));
      case 1 -> Std.<Integer, Integer, Object>collect(upTo(n), i -> body)
          .map(all -> all.stream().mapToInt(Integer::intValue).sum());
      case 2 -> Std.<Turn, Object>iterate(new Turn(0, 0), turn -> turn.at < n,
          turn -> body.map(v -> new Turn(turn.at + 1, turn.sum + v))).map(Turn::sum);
      default -> byHand(n, 0, body);
    };
  }

  static Comp<Integer, Object> each(Random way, int n, Comp<Integer, Object> body) {
    return way.nextBoolean() ? Std.<Integer, Object>forEach(upTo(n), i -> body).map(done -> 0)
        : byHand(n, body);
  }

  /** Gives its part's value and the state it ended with, as one number. */
  static Handler<St, Integer, Integer, Object> state(int from, int way) {
    return folding(St.class, from, (s, a) -> a * 31 + s, op -> switch (op) {
      case St.Get get -> switch (way) {
        case 0 -> on(get, (s, k) -> k.apply(s, s));
        case 1 -> on(get, (s, k) -> k.apply(s, s).map(x -> x));           // the rest is taken off, and put back
        case 2 -> keep(get, (s, k) -> k.apply(s, s));
        default -> on(get, (s, k) -> defer(() -> k.apply(s, s)));
      };
      case St.Put put -> switch (way) {
        case 0 -> on(put, (s, k) -> k.apply(s, put.state));
        case 1 -> on(put, (s, k) -> k.apply(s, put.state).flatMap(Fx::pure));
        case 2 -> keep(put, (s, k) -> k.apply(s, put.state));
        default -> on(put, (s, k) -> pure(0).flatMap(none -> k.apply(s, put.state)));
      };
    });
  }

  static Handler<Fl, Integer, Integer, Object> trying(int way) {
    return folding(Fl.class, null, (s, a) -> a, op -> switch (way) {
      case 0 -> leave(-1);
      case 1 -> switch (op) { case Fl.Miss miss -> on(miss, (s, k) -> pure(-1)); };
      default -> switch (op) { case Fl.Miss miss -> on(miss, (s, k) -> defer(() -> pure(-1))); };
    });
  }

  static Handler<Ch, Integer, Integer, Object> first(int way) {
    return folding(Ch.class, null, (s, a) -> a, op -> switch (op) {
      case Ch.Pick pick -> switch (way) {
        case 0 -> answer(pick, pick.one);
        case 1 -> on(pick, (s, k) -> k.apply(pick.one, s));
        case 2 -> keep(pick, (s, k) -> k.apply(pick.one, s));
        default -> on(pick, (s, k) -> k.apply(pick.one, s).map(x -> x));
      };
    });
  }

  static Handler<Ch, Integer, Integer, Object> both(boolean way) {
    return folding(Ch.class, null, (s, a) -> a, op -> switch (op) {
      case Ch.Pick pick -> on(pick, (s, k) -> way
          ? k.apply(pick.one, s).flatMap(x -> k.apply(pick.other, s).map(y -> x * 7 + y))
          : k.apply(pick.one, s).flatMap(x -> k.apply(pick.other, s).flatMap(y -> pure(x * 7 + y))));
    });
  }

  /** What a writing of the program gave, and what it noted on the way. */
  static String run(T program, long way) {
    var notes = new ArrayList<String>();
    String gave;
    try {
      gave = "= " + Fx.run(new Writing(new Random(way), notes).of(program));
    } catch (IllegalStateException thrown) {
      var with = new ArrayList<String>();
      for (Throwable added : thrown.getSuppressed()) if (!(added instanceof Fx.Where)) with.add(added.getMessage());
      gave = "! " + thrown.getMessage() + " with " + with;
    }
    return gave + " " + notes;
  }

  /** Whatever was opened is closed once, and the last opened first. */
  static String unclosed(String outcome) {
    var open = new ArrayDeque<String>();
    String notes = outcome.substring(outcome.lastIndexOf('[') + 1, outcome.length() - 1);
    for (String note : notes.isEmpty() ? new String[0] : notes.split(", ")) {
      if (note.startsWith("open ")) open.push(note.substring(5));
      if (note.startsWith("close ") && (open.isEmpty() || !open.pop().equals(note.substring(6)))) return note;
    }
    return open.isEmpty() ? null : "never closed: " + open;
  }

  @Test
  void everyWayOfWritingAProgramGivesTheSame() {
    Random r = new Random(20261128);
    int once = 0;
    for (int n = 0; n < 3000; n++) {
      T program = gen(r, 5, false, false, false, new int[] {0});
      String canonical = run(program, 0);
      for (long way = 1; way <= 8; way++) {
        assertEquals(canonical, run(program, way), "program " + n + ", way " + way + ": " + program);
      }
      if (!twice(program)) {
        once++;
        assertEquals(null, unclosed(canonical), "program " + n + ": " + program + " gave " + canonical);
      }
    }
    assertTrue(once > 500, "programs with no rest gone on with twice: " + once);
  }
}
