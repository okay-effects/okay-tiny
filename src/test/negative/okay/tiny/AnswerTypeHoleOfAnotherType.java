// javac: incompatible types: String cannot be converted to Integer
package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.function.Function;
import okay.tiny.Fx.Comp;

/** printf's hole is of an int, the type the shift gave the answer: a string in it is refused. */
class AnswerTypeHoleOfAnotherType {
  static <I, R> Control<String, I, Function<Integer, Comp<I, R>>, R> anInt() {
    return Control.shift(k -> pure((Integer n) -> k.apply(String.valueOf(n))));
  }

  static Comp<String, Object> said() {
    return Control.reset(AnswerTypeHoleOfAnotherType.<String, Object>anInt().map(s -> "n = " + s))
        .flatMap(f -> f.apply("forty-two"));
  }
}
