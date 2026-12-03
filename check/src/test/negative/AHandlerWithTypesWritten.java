// javac: AHandlerWithTypesWritten.java:21: error: okay-tiny: a handler is put with its type arguments written
package check;

import static okay.tiny.Fx.*;

import okay.tiny.Fx;
import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** R written says the handlers answer Log too; none does. A file with no annotation: the check is of every file. */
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
