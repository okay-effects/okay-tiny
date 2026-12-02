// javac: AStatementOfACaseOfASwitchExpression.java:15: error: @Direct: a $ in a statement of a case of a switch
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AStatementOfACaseOfASwitchExpression {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x(int n) {
    int got = switch (n) {
      case 0 -> {
        $(Count.state.put(1));
        yield 0;
      }
      default -> n;
    };
    return pure(got);
  }
}
