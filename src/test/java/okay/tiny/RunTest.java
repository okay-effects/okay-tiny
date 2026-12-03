package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** run(program, handler): a program and its one handler in one call — what it gives inferred by javac. */
class RunTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }
  interface Odd { Fail<String, Odd> fail = Fail.of(Odd.class); }

  static <R extends Count> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Count.state.<R>put(n + 1).map(x -> n * 10));
  }

  static <R extends Odd> Comp<Integer, R> half(int n) {
    return n % 2 == 0 ? pure(n / 2) : Odd.fail.with(n + " is odd");
  }

  @Test
  void aHandlerThatLeavesTheType() {
    int thirty = run(counted(), Count.state.local(3));
    assertEquals(30, thirty);
  }

  @Test
  void aHandlerThatGivesATypeOfItsOwn() {
    assertEquals(new Final<>(4, 30), run(counted(), Count.state.from(3)));
    assertEquals(Optional.of(2), run(half(4), Odd.fail.option()));
    assertEquals(Optional.empty(), run(half(3), Odd.fail.option()));
    assertEquals(new Told<>(List.of("a"), 1), run(Log.emit.<Log>tell("a").map(x -> 1), Log.emit.told()));
  }

  static <R extends Count & Log> Comp<Integer, R> countedAndTold() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n * 10));
  }

  static <R extends Count & Log & Odd> Comp<Integer, R> checked() {
    return RunTest.<R>countedAndTold().flatMap(n -> n % 20 == 0 ? Odd.fail.<Integer, R>with("even tens") : pure(n));
  }

  /** Several handlers, the outermost first, what each gives inferred (sound with okay-tiny-check: check/). */
  @Test
  void severalHandlers() {
    assertEquals(new Told<>(List.of("saw 3"), new Final<>(3, 30)),
        run(countedAndTold(), Log.emit.told(), Count.state.from(3)));
    assertEquals(Optional.of(new Final<>(3, 30)),
        run(checked(), Odd.fail.option(), Log.emit.to(x -> {}), Count.state.from(3)));
    assertEquals(Optional.empty(), run(checked(), Odd.fail.option(), Log.emit.to(x -> {}), Count.state.from(2)));
  }
}
