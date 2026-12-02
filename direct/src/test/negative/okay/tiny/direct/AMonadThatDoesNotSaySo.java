// javac: AMonadThatDoesNotSaySo.java:20: error: no suitable method found for $(
package okay.tiny.direct;

import static okay.tiny.direct.Do.$;

import java.util.List;

class AMonadThatDoesNotSaySo {
  record Box<A>(A value) {
    static <A> Box<A> pure(A value) { return new Box<>(value); }

    static <A, B> Box<B> bind(Box<A> first, java.util.function.Function<A, Box<B>> next) {
      return next.apply(first.value());
    }
  }

  @Direct
  static Box<Integer> x() {
    int said = 1;
    int got = $(Box.pure(said));
    return Box.pure(got);
  }
}
