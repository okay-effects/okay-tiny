// javac: ALoopInALambda.java:18: error: @Direct: a loop, a switch, or an if that changes what follows it, with a $, in a lambda
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

import java.util.List;

class ALoopInALambda {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** What a loop is made into returns what the lambda gives: a type javac infers only after the plugin. */
  @Direct
  static <R extends Count> Comp<List<Integer>, R> x(List<Integer> items) {
    return collect(items, item -> {
      int sum = 0;
      while (sum < item) sum += $(Count.state.get());
      return pure(sum);
    });
  }
}
