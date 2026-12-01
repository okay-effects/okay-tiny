// javac: ALocalOfOneCaseUsedInAnother.java:15: error: @Direct: a local declared in one case and used in a later one
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ALocalOfOneCaseUsedInAnother {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    int got = 0;
    switch (got) {
      case 1:
        int t = $(Count.state.get());
        break;
      default:
        t = 2;
        got = t;
        break;
    }
    return pure(got);
  }
}
