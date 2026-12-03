// javac and the check: NothingHandled.java:20: error: okay-tiny: counted() asks Count, Log, which no handler answers
package check;

import static okay.tiny.Fx.*;

import okay.tiny.Fx;
import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** run of a program that still asks: javac says no suitable method, the check says what is asked. */
class NothingHandled {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }

  static Integer ran() {
    return run(counted());
  }
}
