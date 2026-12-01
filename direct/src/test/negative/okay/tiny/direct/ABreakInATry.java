// javac: ABreakInATry.java:14: error: @Direct: a break or continue of a loop that has a $, inside a try
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ABreakInATry {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    int i = 0;
    while (i < 5) {
      Integer n = $(Count.state.get());
      try {
        if (n > i) break;
      } catch (RuntimeException e) {
        i = -1;
      }
      i++;
    }
    return pure(i);
  }
}
