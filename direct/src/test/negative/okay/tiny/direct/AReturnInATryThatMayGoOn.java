// javac: AReturnInATryThatMayGoOn.java:13: error: @Direct: a return in a try that has a $, where it may also go on
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AReturnInATryThatMayGoOn {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    try {
      Integer now = $(Count.state.get());
      if (now > 0) return pure(now);
    } catch (IllegalStateException failed) {
      return pure(0);
    }
    return pure(-1);
  }
}
