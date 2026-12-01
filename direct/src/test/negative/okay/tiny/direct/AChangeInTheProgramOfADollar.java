// javac: AChangeInTheProgramOfADollar.java:14: error: @Direct: n is changed in the program of a $
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AChangeInTheProgramOfADollar {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    int n = 0;
    $(Count.state.put(n++));
    return pure(n);
  }
}
