// javac: AFinallyThatChangesWhatFollows.java:16: error: @Direct: a finally that changes closed, which is used after
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AFinallyThatChangesWhatFollows {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Boolean, R> x() {
    boolean closed = false;
    try {
      $(Count.state.get());
    } finally {
      closed = true;
    }
    return pure(closed);
  }
}
