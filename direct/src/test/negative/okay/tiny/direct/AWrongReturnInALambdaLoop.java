// javac: AWrongReturnInALambdaLoop.java:21: error: incompatible types: inference variable A has incompatible bounds
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

import java.util.List;

class AWrongReturnInALambdaLoop {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** A loop in a lambda is made methods of no type; what the lambda returns is still checked against its own. */
  @Direct
  static <R extends Count> Comp<Integer, R> x(List<Integer> items) {
    return fold(items, 0, (sum, item) -> {
      int s = sum;
      while (s < item) {
        s += $(Count.state.get());
      }
      return pure("not a number");
    });
  }
}
