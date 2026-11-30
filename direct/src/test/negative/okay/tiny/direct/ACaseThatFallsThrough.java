// javac: ACaseThatFallsThrough.java:15: error: @Direct: a case that falls into the next
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ACaseThatFallsThrough {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x(int n) {
    int got = 0;
    switch (n) {
      case 1:
        got = $(Count.state.get());
      case 2:
        got += 2;
        break;
      default:
        break;
    }
    return pure(got);
  }
}
