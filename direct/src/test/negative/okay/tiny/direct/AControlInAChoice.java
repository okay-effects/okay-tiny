// javac: AControlInAChoice.java:18: error: @Direct: in a method of Control a $ in a branch of ?:
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;

import java.util.function.Function;
import okay.tiny.Control;

class AControlInAChoice {
  static <I, R> Control<String, I, Function<Integer, Comp<I, R>>, R> anInt() {
    return Control.shift(k -> pure((Integer n) -> k.apply(String.valueOf(n))));
  }

  @Direct
  static <R> Control<String, String, Function<Integer, Comp<String, R>>, R> either(boolean words) {
    String said = words
        ? "n = " + $(anInt()) : "none";
    return Control.pure(said);
  }
}
