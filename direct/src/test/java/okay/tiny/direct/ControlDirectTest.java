package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import okay.tiny.Has;
import okay.tiny.Control;
import okay.tiny.Control.Hole;
import okay.tiny.Fx;
import okay.tiny.Std.State;
import org.junit.jupiter.api.Test;

/** $ of a Control in a @Direct method: a chain of Control.bind, its answer types inferred and checked by javac. */
class ControlDirectTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                             Handler<Count, X, A, ? super M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }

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
    assertEquals("601/702", run(Has.<String>top().then(at -> count(at, Count.state.local(5))).handle(
        Control.reset(ControlDirectTest.<Count>counted()))));
  }

  // ---- loops: a turn keeps the answer type; what follows the loop changes it as it will

  /** A loop of a state of the row, then a hole: the loop is at one answer type, the hole after it changes it. */
  @Direct
  static <R extends Count> Control<String, String, Hole<Integer, String, R>, R> summedThenAHole(int n) {
    int total = 0;
    for (int i = 0; i < n; i++) {
      total = total + $(Count.state.get());
      $(Count.state.update(x -> x + 1));
    }
    String h = $(anInt());
    return Control.pure(total + ":" + h);
  }

  @Test
  void aLoopThenAHole() {
    assertEquals("12:9", run(Has.<String>top().then(at -> count(at, Count.state.local(3))).handle(
        Control.reset(ControlDirectTest.<Count>summedThenAHole(3)).flatMap(f -> f.fill(9)))));
  }

  /** A shift in each turn of a for-each, the rest of the method gone on with twice: every sign of every item. */
  @Direct
  static <R> Control<Integer, String, String, R> signs(List<Integer> items) {
    int sum = 0;
    for (int item : items) {
      int signed = $(Control.shift(k -> k.apply(item).flatMap(a -> k.apply(-item).map(b -> a + "|" + b))));
      sum = sum + signed;
    }
    return Control.pure(sum);
  }

  @Test
  void aShiftInEachTurn() {
    assertEquals("3|-1|1|-3", run(Control.reset(signs(List.of(1, 2)).map(x -> "" + x))));
  }

  /** while (true) with a break, and a do-while: what each changed is what follows them. */
  @Direct
  static <R extends Count> Control<String, String, String, R> broken() {
    int i = 0;
    while (true) {
      if (i >= 3) break;
      $(Count.state.update(x -> x * 2));
      i++;
    }
    int j = 0;
    do {
      j = j + $(Count.state.get());
    } while (j < 100);
    return Control.pure(i + "," + j);
  }

  @Test
  void aBreakAndADoWhile() {
    assertEquals("3,104", run(Has.<String>top().then(at -> count(at, Count.state.local(1))).handle(
        Control.reset(ControlDirectTest.<Count>broken()))));
  }

  /** 200 000 turns on a stack of 256k: a turn is a step of the machine. */
  @Direct
  static <R extends Count> Control<Integer, Integer, Integer, R> counting(int n) {
    int seen = 0;
    while (seen < n) {
      seen = seen + $(Count.state.get());
    }
    return Control.pure(seen);
  }

  @Test
  void aLongLoopTakesNoStack() throws InterruptedException {
    AtomicReference<Object> got = new AtomicReference<>();
    Thread t = new Thread(null, () -> {
      try {
        got.set(run(Has.<Integer>top().then(at -> count(at, Count.state.local(1))).handle(
            Control.reset(ControlDirectTest.<Count>counting(200_000)))));
      } catch (Throwable e) {
        got.set(e);
      }
    }, "small", 256 * 1024);
    t.start();
    t.join();
    assertEquals(200_000, got.get());
  }

  /** A loop after a hole: the answer type there is not written, so the loop is generic in it, and javac infers it. */
  @Direct
  static <R extends Count> Control<String, String, Hole<Integer, String, R>, R> aHoleThenALoop(int n) {
    String h = $(anInt());
    int total = 0;
    for (int i = 0; i < n; i++) {
      total = total + $(Count.state.get());
    }
    return Control.pure(h + ":" + total);
  }

  @Test
  void aLoopAfterAHole() {
    assertEquals("9:6", run(Has.<String>top().then(at -> count(at, Count.state.local(2))).handle(
        Control.reset(ControlDirectTest.<Count>aHoleThenALoop(3)).flatMap(f -> f.fill(9)))));
  }
}
