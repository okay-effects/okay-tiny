// javac and the check: AnEffectLeftUnhandled.java:20: error: okay-tiny: counted() asks Log, which no handler around it answers
package check;

import static okay.tiny.Fx.*;

import okay.tiny.Fx;
import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** A program asks Log, and its handler is forgotten: javac refuses it in its words, and the check says which. */
class AnEffectLeftUnhandled {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }

  static Integer ran() {
    return run(Fx.<Integer>top().handler(Count.state.local(3)).handle(counted()));
  }
}
