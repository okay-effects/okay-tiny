package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Monads.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.function.Function;
import okay.tiny.Std.Choice;
import okay.tiny.Std.Prompt;
import org.junit.jupiter.api.Test;

/**
 * Laws, on random values: Monads.from is a monad morphism — a monad's pure and bind are the program's, under the
 * effect's handler — and shift and reset, shift0 and dollar, mean what their equations say.
 */
class LawsTest {
  static final int CASES = 300;
  final Random random = new Random(20261203);

  // ---- from: Optional into Maybe, List into Choice

  Optional<Integer> anOptional() { return random.nextInt(4) == 0 ? Optional.empty() : Optional.of(random.nextInt(9)); }

  Function<Integer, Optional<Integer>> anOptionalFunction() {
    int k = random.nextInt(5);
    return x -> (x + k) % 3 == 0 ? Optional.empty() : Optional.of(x * 2 + k);
  }

  static Optional<Integer> underMaybe(Comp<Integer, Maybe> program) {
    return run(Fx.<Optional<Integer>>top().handler(Monads.<Integer, Object>maybe()).handle(program));
  }

  @Test
  void fromOfOptionalIsAMorphism() {
    for (int i = 0; i < CASES; i++) {
      int x = random.nextInt(9);
      Optional<Integer> m = anOptional();
      Function<Integer, Optional<Integer>> f = anOptionalFunction();
      assertEquals(Optional.of(x), underMaybe(Monads.<Integer, Maybe>from(Optional.of(x))));      // pure
      assertEquals(m.flatMap(f),                                                                  // bind
          underMaybe(Monads.<Integer, Maybe>from(m).flatMap(y -> Monads.<Integer, Maybe>from(f.apply(y)))));
      assertEquals(m, underMaybe(Monads.<Integer, Maybe>from(m)));                                // the value
    }
  }

  List<Integer> aList() {
    List<Integer> out = new ArrayList<>();
    for (int n = random.nextInt(4); n > 0; n--) out.add(random.nextInt(9));
    return out;
  }

  Function<Integer, List<Integer>> aListFunction() {
    int k = random.nextInt(3);
    return x -> x % 3 == k ? List.of() : List.of(x, x + k);
  }

  static List<Integer> underAll(Comp<Integer, Choice> program) {
    return run(Fx.<List<Integer>>top().handler(Std.<Integer, Object>all()).handle(program));
  }

  @Test
  void fromOfListIsAMorphism() {
    for (int i = 0; i < CASES; i++) {
      int x = random.nextInt(9);
      List<Integer> m = aList();
      Function<Integer, List<Integer>> f = aListFunction();
      assertEquals(List.of(x), underAll(Monads.<Integer, Choice>from(List.of(x))));
      assertEquals(m.stream().flatMap(y -> f.apply(y).stream()).toList(),
          underAll(Monads.<Integer, Choice>from(m).flatMap(y -> Monads.<Integer, Choice>from(f.apply(y)))));
    }
  }

  // ---- shift and reset

  interface Ctl { Prompt<Integer, Ctl> p = Prompt.of(Ctl.class); }

  /** A context of the rest up to the delimiter: a few steps, each a function of the value. */
  Function<Comp<Integer, Ctl>, Comp<Integer, Ctl>> aContext() {
    int a = random.nextInt(5), b = random.nextInt(5) + 1;
    return switch (random.nextInt(3)) {
      case 0 -> c -> c.map(x -> x + a);
      case 1 -> c -> c.map(x -> x * b).map(x -> x - a);
      default -> c -> c.flatMap(x -> pure(x * b + a));
    };
  }

  /** A body of a shift: k gone on with none, once or twice. */
  Function<Function<? super Integer, Comp<Integer, Ctl>>, Comp<Integer, Ctl>> aBody() {
    int v = random.nextInt(9), w = random.nextInt(9);
    return switch (random.nextInt(3)) {
      case 0 -> k -> pure(v);
      case 1 -> k -> k.apply(v).map(r -> r + w);
      default -> k -> k.apply(v).flatMap(r -> k.apply(w).map(s -> r * 10 + s));
    };
  }

  static int value(Comp<Integer, Object> program) { return run(program); }

  @Test
  void resetOfAValueIsTheValue() {
    for (int i = 0; i < CASES; i++) {
      int v = random.nextInt(99);
      assertEquals(v, value(reset(Ctl.p, Fx.<Integer, Ctl>pure(v))));
    }
  }

  @Test
  void aShiftThatGoesOnOnceIsNothing() {
    for (int i = 0; i < CASES; i++) {
      int v = random.nextInt(99);
      Function<Comp<Integer, Ctl>, Comp<Integer, Ctl>> e = aContext();
      assertEquals(value(reset(Ctl.p, e.apply(Fx.<Integer, Ctl>pure(v)))),
          value(reset(Ctl.p, e.apply(Ctl.p.<Integer, Ctl>shift(k -> k.apply(v))))));
    }
  }

  /** reset(E[shift(k -> g(k))]) = reset(g(x -> reset(E[x]))): the rest is k, and the body is under a reset. */
  @Test
  void shiftGivesTheRestUpToItsReset() {
    for (int i = 0; i < CASES; i++) {
      Function<Comp<Integer, Ctl>, Comp<Integer, Ctl>> e = aContext();
      var g = aBody();
      int shifted = value(reset(Ctl.p, e.apply(Ctl.p.<Integer, Ctl>shift(g::apply))));
      int written = value(reset(Ctl.p, g.apply(x -> reset(Ctl.p, e.apply(Fx.<Integer, Ctl>pure(x))))));
      assertEquals(written, shifted);
    }
  }

  /** dollar(r, E[shift0(k -> g(k))]) = g(x -> dollar(r, E[x])): shift0's body is where the delimiter was. */
  @Test
  void shift0GivesTheRestAndLeavesItsDelimiter() {
    for (int i = 0; i < CASES; i++) {
      Function<Comp<Integer, Ctl>, Comp<Integer, Ctl>> e = aContext();
      var g = aBody();
      int r = random.nextInt(5);
      Function<Integer, Comp<Integer, Object>> ret = x -> pure(x * 3 + r);
      int shifted = value(dollar(Ctl.p, ret, e.apply(Ctl.p.<Integer, Ctl>shift0(g::apply))));
      int written = value(Fx.<Integer, Object>defer(() -> castRow(g.apply(x ->
          castRow(dollar(Ctl.p, ret, e.apply(Fx.<Integer, Ctl>pure(x))))))));
      assertEquals(written, shifted);
    }
  }

  /** A program of no effect left, said of any row: what written by hand above takes as its own. */
  @SuppressWarnings("unchecked")
  static <R> Comp<Integer, R> castRow(Comp<Integer, ?> program) { return (Comp<Integer, R>) program; }
}
