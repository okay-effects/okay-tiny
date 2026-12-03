package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.function.Function;
import okay.tiny.Control;
import okay.tiny.Fx;
import okay.tiny.Std.State;
import org.junit.jupiter.api.Test;

/** $ of a Control in a @Direct method: a chain of Control.bind, its answer types inferred and checked by javac. */
class ControlDirectTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  static <I, R> Control<String, I, Function<Integer, Comp<I, R>>, R> anInt() {
    return Control.shift(k -> pure((Integer n) -> k.apply(String.valueOf(n))));
  }

  static <I, R> Control<String, I, Function<String, Comp<I, R>>, R> aString() {
    return Control.shift(k -> pure((String s) -> k.apply(s)));
  }

  /** "%d is %s", in direct style: each $ a hole, the answer type a function of what fills it. */
  @Direct
  static <R> Control<String, String, Function<Integer, Comp<Function<String, Comp<String, R>>, R>>, R> format() {
    String n = $(anInt());
    String said = n + " is ";
    String s = $(aString());
    return Control.pure(said + s);
  }

  static <R> Comp<String, R> filled(int n, String s) {
    return Control.reset(ControlDirectTest.<R>format()).flatMap(f -> f.apply(n)).flatMap(g -> g.apply(s));
  }

  @Test
  void printfInDirectStyle() {
    assertEquals("42 is the answer", run(Fx.<String>top().handle(filled(42, "the answer"))));
  }

  /** An if with a $ in each branch: both change the answer type alike; a local given its value in the branches. */
  @Direct
  static <R> Control<String, String, Function<Integer, Comp<String, R>>, R> either(boolean words) {
    String said;
    if (words) {
      said = "n = " + $(anInt());
    } else {
      said = $(anInt()) + " it is";
    }
    String more = said + ".";
    return Control.pure(more);
  }

  @Test
  void anIfWithADollarInEachBranch() {
    assertEquals("n = 7.", run(Fx.<String>top().handle(
        Control.reset(ControlDirectTest.<Object>either(true)).flatMap(f -> f.apply(7)))));
    assertEquals("7 it is.", run(Fx.<String>top().handle(
        Control.reset(ControlDirectTest.<Object>either(false)).flatMap(f -> f.apply(7)))));
  }

  /** An if with a $ in one branch that returns, as a guard: what follows is the other way's. */
  @Direct
  static <R> Control<Integer, Integer, String, R> guarded(int x) {
    if (x < 0) {
      int doubled = $(Control.<Integer, Integer, String, R>shift(k -> pure("negative")));
      return Control.pure(doubled);
    }
    int y = $(Control.<Integer, Integer, String, R>shift(k -> k.apply(x).flatMap(a -> k.apply(x + 1)
        .map(b -> a + "," + b))));
    int z = y * 10;
    return Control.pure(z);
  }

  @Test
  void aGuardAndTheRestGoneOnWithTwice() {
    assertEquals("negative", run(Fx.<String>top().handle(Control.reset(ControlDirectTest.<Object>guarded(-1)))));
    assertEquals("30,40", run(Fx.<String>top().handle(Control.reset(ControlDirectTest.<Object>guarded(3)))));
  }

  /** A local that changes after a $, gone on with twice: each way with its own; a state of the row, lifted. */
  @Direct
  static <R extends Count> Control<Integer, Integer, String, R> counted() {
    int total = $(Control.<Integer, String, R>lift(Count.state.<R>get()));
    int step = $(Control.<Integer, Integer, String, R>shift(k -> k.apply(1).flatMap(a -> k.apply(2)
        .map(b -> a + "/" + b))));
    total = total + step;
    total = total * 100;
    $(Control.<Void, Integer, R>lift(Count.state.<R>put(total)));
    int after = $(Control.<Integer, Integer, R>lift(Count.state.<R>get()));
    return Control.pure(after + step);
  }

  @Test
  void aChangingLocalAndAState() {
    assertEquals("601/702", run(Fx.<String>top().handler(Count.state.local(5)).handle(
        Control.reset(ControlDirectTest.<Count>counted()))));
  }
}
