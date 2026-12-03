// javac: AHandlerWithTypesWritten.java:21: error: okay-tiny: a handler is put with its type arguments written
package okay.tiny.direct;

import static okay.tiny.Fx.*;

import okay.tiny.Fx;
import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** Not a @Direct method: the plugin checks every file. R written says the handlers answer Log too; none does. */
class AHandlerWithTypesWritten {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }

  static <R extends Count & Log> Integer sneaky() {
    return run(Fx.<Integer>top()
        .<R, Integer>handler(Count.state.local(3))
        .handle(AHandlerWithTypesWritten.<R>counted()));
  }
}
