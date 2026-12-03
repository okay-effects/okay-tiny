// javac: RunWithAHandlerMissing.java:17: error: no suitable method found for run
package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;

/** run(program, handler) with Log left without a handler: javac refuses it. */
class RunWithAHandlerMissing {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }

  static Object ran() {
    return run(counted(), Count.state.from(3));
  }
}
