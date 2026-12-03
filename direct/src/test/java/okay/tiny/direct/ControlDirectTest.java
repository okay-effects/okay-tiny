package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;
import static org.junit.jupiter.api.Assertions.assertEquals;

import okay.tiny.Control;
import okay.tiny.Control.Hole;
import okay.tiny.Fx;
import okay.tiny.Std.State;
import org.junit.jupiter.api.Test;

/** $ of a Control in a @Direct method: a chain of Control.bind, its answer types inferred and checked by javac. */
class ControlDirectTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  static <I, R> Control<String, I, Hole<Integer, I, R>, R> anInt() { return Control.hole(String::valueOf); }

  static <I, R> Control<String, I, Hole<String, I, R>, R> aString() { return Control.hole(s -> s); }

  /** "%d is %s", in direct style: each $ a hole, the answer a Hole of what fills it. */
  @Direct
  static <R> Control<String, String, Hole<Integer, Hole<String, String, R>, R>, R> format() {
    String n = $(anInt());
    String said = n + " is ";
    String s = $(aString());
    return Control.pure(said + s);
  }

  @Test
  void printfInDirectStyle() {
    String said = run(Control.reset(format()).flatMap(f -> f.fill(42)).flatMap(g -> g.fill("the answer")));
    assertEquals("42 is the answer", said);
  }

  /** A hole written in place, of any type: what fills it shown by the function given. */
  @Direct
  static <R> Control<String, String, Hole<Double, String, R>, R> price() {
    String amount = $(Control.hole((Double x) -> String.format("%.2f", x)));
    return Control.pure("total " + amount);
  }

  @Test
  void aHoleWrittenInPlace() {
    assertEquals("total 2.50", run(Control.reset(price()).flatMap(f -> f.fill(2.5))));
  }

  /** An if with a $ in each branch: both change the answer type alike; a local given its value in the branches. */
  @Direct
  static <R> Control<String, String, Hole<Integer, String, R>, R> either(boolean words) {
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
    assertEquals("n = 7.", run(Control.reset(either(true)).flatMap(f -> f.fill(7))));
    assertEquals("7 it is.", run(Control.reset(either(false)).flatMap(f -> f.fill(7))));
  }

  /** An if with a $ in one branch that returns, as a guard: what follows is the other way's. */
  @Direct
  static <R> Control<Integer, Integer, String, R> guarded(int x) {
    if (x < 0) {
      int doubled = $(Control.shift(k -> pure("negative")));
      return Control.pure(doubled);
    }
    int y = $(Control.shift(k -> k.apply(x).flatMap(a -> k.apply(x + 1)
        .map(b -> a + "," + b))));
    int z = y * 10;
    return Control.pure(z);
  }

  @Test
  void aGuardAndTheRestGoneOnWithTwice() {
    assertEquals("negative", run(Control.reset(guarded(-1))));
    assertEquals("30,40", run(Control.reset(guarded(3))));
  }

  /**
   * A local that changes after a $, gone on with twice: each way with its own; a shift with no type said, javac
   * infers it in the chain. A program of the row is asked with $ as it is — the plugin lifts it — or by
   * Control.lift, said.
   */
  @Direct
  static <R extends Count> Control<Integer, Integer, String, R> counted() {
    int total = $(Count.state.get());
    int step = $(Control.shift(k -> k.apply(1).flatMap(a -> k.apply(2)
        .map(b -> a + "/" + b))));
    total = total + step;
    total = total * 100;
    $(Count.state.put(total));
    int after = $(Control.<Integer, Integer, R>lift(Count.state.<R>get()));
    return Control.pure(after + step);
  }

  @Test
  void aChangingLocalAndAState() {
    assertEquals("601/702", run(Fx.<String>top().handler(Count.state.local(5)).handle(
        Control.reset(ControlDirectTest.<Count>counted()))));
  }
}
