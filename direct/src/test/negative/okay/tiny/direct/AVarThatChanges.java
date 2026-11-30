// javac: AVarThatChanges.java:14: error: @Direct: sum changes across a $ and is declared with var: write its type
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AVarThatChanges {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** A copy of what changes is declared with its type; a var says none the plugin could write. */
  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    var sum = 0;
    Integer now = $(Count.state.get());
    sum += now;
    Integer then = $(Count.state.get());
    return pure(sum + then);
  }
}
