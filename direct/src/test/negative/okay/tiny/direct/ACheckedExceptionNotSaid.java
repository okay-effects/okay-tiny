// javac: ACheckedExceptionNotSaid.java:18: error: unreported exception java.io.IOException
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ACheckedExceptionNotSaid {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  static String read(int n) throws java.io.IOException { return "" + n; }

  @Direct
  static <R extends Count> Comp<String, R> x() {
    int got = $(Count.state.get());
    $(Count.state.put(got + 1));
    String one = "a";
    String two = read(got);
    return pure(one + two);
  }
}
