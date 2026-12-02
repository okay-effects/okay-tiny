// javac: ACatchOfACheckedExceptionNeverThrown.java:16: error: exception java.io.IOException is never thrown
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ACatchOfACheckedExceptionNeverThrown {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    try {
      Integer now = $(Count.state.get());
      return pure(now);
    } catch (java.io.IOException e) {
      return pure(0);
    }
  }
}
