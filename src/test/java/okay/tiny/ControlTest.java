package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Delimited control: shift0 and dollar, shift and reset — a delimiter a handler, shift0 its operation. */
class ControlTest {
  interface Ctl { Prompt<Integer, Ctl> p = Prompt.of(Ctl.class); }
  interface Outer { Prompt<String, Outer> p = Prompt.of(Outer.class); }
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** reset(shift(k -> k(1) + k(2)) * 10): the rest, times ten, gone on with twice, each under the delimiter. */
  static <R extends Ctl> Comp<Integer, R> twice() {
    return Ctl.p.<Integer, R>shift(k -> k.apply(1).flatMap(a -> k.apply(2).map(b -> a + b))).map(x -> x * 10);
  }

  @Test
  void shiftGoesOnWithTheRestUpToItsReset() {
    assertEquals(30, run(Fx.<Integer>top().handle(reset(Ctl.p, twice()))));
  }

  @Test
  void aBodyThatDoesNotGoOnIsWhatTheResetGives() {
    Comp<Integer, Ctl> left = Ctl.p.<Integer, Ctl>shift(k -> pure(7)).map(x -> x * 100);
    assertEquals(7, run(Fx.<Integer>top().handle(reset(Ctl.p, left))));
  }

  /** reset(1 + reset(shift0 k1. shift0 k2. 10)): shift0's body is outside its delimiter, so the second reaches the
   *  outer one, and 1 + [] is left: 10. With shift each body has a delimiter of its own: 1 + 10. */
  @Test
  void shift0ReachesTheDelimiterAroundItsOwn() {
    Comp<Integer, Ctl> inner0 = Ctl.p.<Integer, Ctl>shift0(k1 -> Ctl.p.<Integer, Ctl>shift0(k2 -> pure(10)));
    assertEquals(10, run(Fx.<Integer>top().handle(reset(Ctl.p, reset(Ctl.p, inner0).map(x -> 1 + x)))));
    Comp<Integer, Ctl> inner = Ctl.p.<Integer, Ctl>shift(k1 -> Ctl.p.<Integer, Ctl>shift(k2 -> pure(10)));
    assertEquals(11, run(Fx.<Integer>top().handle(reset(Ctl.p, reset(Ctl.p, inner).map(x -> 1 + x)))));
  }

  @Test
  void dollarGivesItsValueToItsReturnClause() {
    assertEquals(10, run(Fx.<Integer>top().handle(dollar(Ctl.p, (Integer x) -> pure(x * 2),
        Fx.<Integer, Ctl>pure(5)))));
    // a body that does not go on passes the return clause by; k goes on through it
    assertEquals(-1, run(Fx.<Integer>top().handle(dollar(Ctl.p, (Integer x) -> pure(x * 2),
        Ctl.p.<Integer, Ctl>shift0(k -> pure(-1))))));
    assertEquals(7, run(Fx.<Integer>top().handle(dollar(Ctl.p, (Integer x) -> pure(x * 2),
        Ctl.p.<Integer, Ctl>shift0(k -> k.apply(3).map(six -> six + 1))))));
  }

  /** Two prompts, two effects: a shift to the outer one goes past the inner one, and takes it in its rest. */
  static <R extends Ctl & Outer> Comp<Integer, R> toTheOuter() {
    return Outer.p.<Integer, R>shift(k -> k.apply(1).flatMap(a -> k.apply(2).map(b -> a + "," + b)))
        .map(x -> x + 10);
  }

  @Test
  void eachPromptIsItsOwn() {
    // a reset of Ctl around the shift to Outer, + 10; a reset of Outer around that: the rest k is both
    Comp<String, Object> whole = reset(Outer.p, reset(Ctl.p, toTheOuter()).map(x -> "" + x));
    assertEquals("11,12", run(whole));
  }

  static <R extends Ctl & Count> Comp<Integer, R> counted(Comp<Integer, ? super R> asked) {
    return Fx.<Integer, R>defer(() -> asked).flatMap(x -> Count.state.<R>update(s -> s + x)
        .flatMap(none -> Count.state.<R>get()));
  }

  /** A state outside the delimiter, each way of k from where it was; a state inside, gone on with as the rest. */
  @Test
  void withAState() {
    Comp<Integer, Ctl> asked = Ctl.p.<Integer, Ctl>shift(k -> k.apply(1).flatMap(a -> k.apply(2).map(b -> a * 10 + b)));
    Comp<Integer, Object> part = Fx.<Integer>top().handler(Count.state.local(100)).handle(
        reset(Ctl.p, counted(asked)));
    // under one state: the first way leaves 101, the second goes on from there: 103; 101 * 10 + 103
    assertEquals(1113, run(part));
  }

  /** A hundred thousand shifts one after another take no stack. */
  @Test
  void manyShiftsTakeNoStack() {
    Comp<Integer, Object> loop = iterate(0, n -> n < 100_000, n -> reset(Ctl.p,
        Ctl.p.<Integer, Ctl>shift(k -> k.apply(n + 1))));
    assertEquals(100_000, run(loop));
  }

  /** Generators, the classic use: shift0 gives each value out, and the rest goes on after it. */
  @Test
  void aGenerator() {
    List<Integer> seen = new ArrayList<>();
    Comp<Integer, Object> each = dollar(Ctl.p, (Void done) -> pure(seen.size()),
        Fx.<Void, Ctl>pure(null).flatMap(x -> give(seen, 1)).flatMap(x -> give(seen, 2))
            .flatMap(x -> give(seen, 3)));
    // the return clause sees the end; each yield gives its value to the body, which notes it and goes on
    assertEquals(3, run(each));
    assertEquals(List.of(1, 2, 3), seen);
  }

  static <R extends Ctl> Comp<Void, R> give(List<Integer> seen, int value) {
    return Ctl.p.<Void, R>shift0(k -> {
      seen.add(value);
      return k.apply(null);
    });
  }
}
