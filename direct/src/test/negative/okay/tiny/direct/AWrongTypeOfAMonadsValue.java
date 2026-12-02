// javac: AWrongTypeOfAMonadsValue.java:20: error: incompatible types: inference variable A has incompatible bounds
package okay.tiny.direct;

import static okay.tiny.direct.Do.$;

import java.util.List;
import okay.tiny.Monads;

class AWrongTypeOfAMonadsValue {
  record Box<A>(A value) implements Monads.Monadic<A> {
    static <A> Box<A> pure(A value) { return new Box<>(value); }

    static <A, B> Box<B> bind(Box<A> first, java.util.function.Function<A, Box<B>> next) {
      return next.apply(first.value());
    }
  }

  @Direct
  static Box<Integer> x() {
    String said = $(Box.pure(1));
    return Box.pure(said.length());
  }
}
