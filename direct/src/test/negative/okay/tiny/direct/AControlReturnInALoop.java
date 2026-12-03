// javac: AControlReturnInALoop.java:19: error: @Direct: a return in a loop with a $, in a method of Control
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;

import okay.tiny.Control;
import okay.tiny.Std.State;

class AControlReturnInALoop {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** The loop gives what it changed; a return in it would give the method's value from inside it. */
  @Direct
  static <R extends Count> Control<Integer, Integer, Integer, R> first(int n) {
    int seen = 0;
    while (seen < n) {
      seen = seen + $(Count.state.get());
      if (seen > 10) return Control.pure(seen);
    }
    return Control.pure(seen);
  }
}
