// javac: ATryThatChangesWhatFollows.java:14: error: @Direct: a try-finally that has a $ changes got, which is used after it
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ATryThatChangesWhatFollows {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x(java.util.List<String> log) {
    int got = 0;
    try {
      got = $(Count.state.get());
    } finally {
      log.add("closed");
    }
    return pure(got);
  }
}
