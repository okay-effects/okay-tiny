// javac: AVarThatChangesInALoop.java:14: error: @Direct: sum changes across a $ and is declared with var: write its type
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AVarThatChangesInALoop {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** A loop with a $ is made a method of what it changes, its parameters declared with their types. */
  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    var sum = 0;
    while (sum < 10) sum += $(Count.state.get());
    return pure(sum);
  }
}
