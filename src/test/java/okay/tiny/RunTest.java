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
}
