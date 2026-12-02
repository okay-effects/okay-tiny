// javac: AFinallyThatReadsWhatTheTryChanges.java:14: error: @Direct: a try that has a $ changes x, which its catch or finally reads
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AFinallyThatReadsWhatTheTryChanges {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    int x = 0;
    try {
      x = $(Count.state.get());
    } finally {
      System.out.println(x);
    }
    return pure(1);
  }
}
