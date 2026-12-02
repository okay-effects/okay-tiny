// javac: ACatchOfSeveralTypes.java:17: error: @Direct: a catch of several types, in a try that has a $
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ACatchOfSeveralTypes {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    try {
      Integer now = $(Count.state.get());
      return pure(now);
    }
    catch (IllegalStateException | ArithmeticException failed) {
      return pure(0);
    }
  }
}
