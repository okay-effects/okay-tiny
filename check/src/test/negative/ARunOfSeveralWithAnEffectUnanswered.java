// javac: ARunOfSeveralWithAnEffectUnanswered.java:21: error: okay-tiny: this program asks check.ARunOfSeveralWithAnEffectUnanswered.Log, which none of the handlers answers
package check;

import static okay.tiny.Fx.*;

import okay.tiny.Std.Emit;
import okay.tiny.Std.Fail;
import okay.tiny.Std.State;

/** Two handlers in one run, Count's and Odd's: javac infers the set inside them with the program, Log in it. */
class ARunOfSeveralWithAnEffectUnanswered {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }
  interface Odd { Fail<String, Odd> fail = Fail.of(Odd.class); }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }

  static Object ran() {
    return run(counted(), Odd.fail.option(), Count.state.local(3));
  }
}
