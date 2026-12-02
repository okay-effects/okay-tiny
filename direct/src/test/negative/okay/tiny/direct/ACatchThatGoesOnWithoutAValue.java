// javac: ACatchThatGoesOnWithoutAValue.java:16: error: @Direct: a catch that goes on, after a try that has a $ and changes got
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ACatchThatGoesOnWithoutAValue {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x(java.util.List<String> log) {
    int got = 0;
    try {
      got = $(Count.state.get());
    } catch (IllegalStateException failed) {
      log.add("failed");
    }
    return pure(got);
  }
}
