package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Answer-type modification: Control, a part whose shift may change the type of its delimiter's answer. */
class AnswerTypesTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  // ---- printf: each hole turns the answer into a function of what fills it

  static <I, R> Control<String, I, Function<Integer, Comp<I, R>>, R> anInt() {
    return Control.shift(k -> pure((Integer n) -> k.apply(String.valueOf(n))));
  }

  static <I, R> Control<String, I, Function<String, Comp<I, R>>, R> aString() {
    return Control.shift(k -> pure((String s) -> k.apply(s)));
  }

  /** "%d is %s": an int, then a string. */
  static <R> Control<String, String, Function<Integer, Comp<Function<String, Comp<String, R>>, R>>, R> format() {
    return AnswerTypesTest.<Function<String, Comp<String, R>>, R>anInt().flatMap(n ->
        AnswerTypesTest.<String, R>aString().map(s -> n + " is " + s));
  }

  @Test
  void printfTakesItsHolesInTurn() {
    Comp<String, Object> said = Control.reset(AnswerTypesTest.<Object>format())
        .flatMap(f -> f.apply(42))
        .flatMap(g -> g.apply("the answer"));
    assertEquals("42 is the answer", run(Fx.<String>top().handle(said)));
  }

  /** The same with Control.hole and the static bind, explicit lambdas: javac infers every answer type. */
  static <R> Control<String, String, Control.Hole<Integer, Control.Hole<String, String, R>, R>, R> holes() {
    return Control.bind(Control.hole((Integer n) -> "" + n), (String n) ->
        Control.bind(Control.hole((String s) -> s), (String s) -> Control.pure(n + " is " + s)));
  }

  @Test
  void printfOfHoles() {
    assertEquals("42 is the answer",
        run(Control.reset(holes()).flatMap(f -> f.fill(42)).flatMap(g -> g.fill("the answer"))));
  }

  /** A part that changes no answer type is a delimited part as reset's: what it gives. */
  @Test
  void aPartWithNoShiftGivesItsValue() {
    Comp<Integer, Object> p = Control.reset(Control.<Integer, Integer, Object>pure(20).map(x -> x + 1)
        .flatMap(x -> Control.pure(x * 2)));
    assertEquals(42, run(Fx.<Integer>top().handle(p)));
  }

  /** The rest gone on with twice, its answers (ints) made a string: the answer type changed by the body. */
  @Test
  void theRestGoneOnWithTwiceIntoAnotherType() {
    Control<Integer, Integer, String, Object> both =
        Control.shift(k -> k.apply(1).flatMap(a -> k.apply(2).map(b -> a + "," + b)));
    Comp<String, Object> p = Control.reset(both.map(x -> x * 10));
    assertEquals("10,20", run(Fx.<String>top().handle(p)));
  }

  /** A body that does not go on: the reset gives what the body gives, of a type the rest never had. */
  @Test
  void aBodyThatLeavesGivesItsOwnType() {
    Control<Integer, Integer, List<String>, Object> left = Control.shift(k -> pure(List.of("left")));
    Comp<List<String>, Object> p = Control.reset(left.map(x -> x + 1));
    assertEquals(List.of("left"), run(Fx.<List<String>>top().handle(p)));
  }

  /** An effect of the row inside: a state asked in the part and in the rest gone on with twice, handled outside. */
  @Test
  void aStateInsideIsHandledOutsideTheReset() {
    Control<Integer, Integer, String, Count> part =
        Control.<Integer, String, Count>lift(Count.state.<Count>get()).flatMap(s ->
            Control.<Integer, Integer, String, Count>shift(k -> k.apply(s).flatMap(a -> k.apply(s + 1)
                .map(b -> a + "/" + b))).flatMap(x ->
                Control.<Integer, Integer, Count>lift(
                        Count.state.<Count>update(n -> n + 1).flatMap(u -> Count.state.<Count>get()))
                    .map(n -> x * 100 + n)));
    Comp<String, Count> p = Control.reset(part);
    assertEquals("506/607", run(Fx.<String>top().handler(Count.state.local(5)).handle(p)));
  }

  // ---- the stack

  static Control<Integer, Integer, Integer, Object> countdown(int n, int acc) {
    return n == 0 ? Control.pure(acc)
        : Control.<Integer, Integer, Object>pure(n).flatMap(x -> countdown(x - 1, acc + 1));
  }

  @Test
  void longChainsTakeNoStack() throws InterruptedException {
    AtomicReference<Object> got = new AtomicReference<>();
    Thread t = new Thread(null, () -> {
      try {
        Control<Integer, Integer, Integer, Object> left = Control.pure(0);
        for (int i = 0; i < 200_000; i++) left = left.flatMap(x -> Control.pure(x + 1));
        int a = run(Fx.<Integer>top().handle(Control.reset(left)));
        int b = run(Fx.<Integer>top().handle(Control.reset(countdown(200_000, 0))));
        got.set(List.of(a, b));
      } catch (Throwable e) {
        got.set(e);
      }
    }, "small", 256 * 1024);
    t.start();
    t.join();
    assertEquals(List.of(200_000, 200_000), got.get());
  }

  // ---- laws of the indexed monad, on random values

  final Random random = new Random(20261203);

  Function<Integer, Control<Integer, Integer, Integer, Object>> aFunction() {
    int c = random.nextInt(7);
    return switch (random.nextInt(3)) {
      case 0 -> x -> Control.pure(x * 3 + c);
      case 1 -> x -> Control.shift(k -> k.apply(x + c).flatMap(a -> k.apply(x - c).map(b -> a + b)));
      default -> x -> Control.shift(k -> pure(x * 7 - c));
    };
  }

  static int reset(Control<Integer, Integer, Integer, Object> c) {
    return run(Fx.<Integer>top().handle(Control.reset(c)));
  }

  @Test
  void theMonadLawsHold() {
    for (int i = 0; i < 300; i++) {
      int a = random.nextInt(100);
      var f = aFunction();
      var g = aFunction();
      Control<Integer, Integer, Integer, Object> m = aFunction().apply(a);
      assertEquals(reset(f.apply(a)), reset(Control.<Integer, Integer, Object>pure(a).flatMap(f)), "left identity");
      assertEquals(reset(m), reset(m.flatMap(Control::pure)), "right identity");
      assertEquals(reset(m.flatMap(f).flatMap(g)), reset(m.flatMap(x -> f.apply(x).flatMap(g))), "associativity");
    }
  }
}
