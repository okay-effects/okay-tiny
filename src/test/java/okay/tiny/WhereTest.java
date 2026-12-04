package okay.tiny;

import static okay.tiny.Fx.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import okay.tiny.Fx.Comp;
import org.junit.jupiter.api.Test;

/** The places a program says of itself (Comp.bind(.., where)), as the stack trace of the Where of a failure. */
class WhereTest {
  sealed interface Stock { record Reserve(String sku) implements Stock, Op<Boolean, Stock> {} }

  static <B, R> Handler<Stock, B, B, R> refusingPots() {
    return handling(Stock.class, op -> switch (op) {
      case Stock.Reserve r -> {
        if (r.sku().equals("pot")) throw new IllegalStateException("no pot");
        yield answer(r, true);
      }
    });
  }

  static <R extends Stock> Comp<Integer, R> line(String sku) {
    return Comp.bind(Fx.<Boolean, Stock, R>perform(new Stock.Reserve(sku)), ok -> pure(ok ? 1 : 0),
        "shop.Order|line|Order.java|12");
  }

  static <R extends Stock> Comp<Integer, R> order() {
    return Comp.bind(WhereTest.<R>line("tea"), tea -> Comp.bind(WhereTest.<R>line("pot"),
        pot -> pure(tea + pot), "shop.Order|order|Order.java|21"), "shop.Order|order|Order.java|20");
  }

  static List<String> places(Throwable thrown) {
    Fx.Where where = (Fx.Where) Arrays.stream(thrown.getSuppressed()).filter(Fx.Where.class::isInstance)
        .findFirst().orElseThrow();
    return Arrays.stream(where.getStackTrace()).map(StackTraceElement::toString).toList();
  }

  @Test
  void thePlacesSaidByHand() {
    IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> run(order(), refusingPots()));
    assertEquals(List.of("shop.Order.line(Order.java:12)", "shop.Order.order(Order.java:21)"), places(thrown));
  }

  @Test
  void noPlaceSaidNone() {
    Comp<Boolean, Stock> asked = perform(new Stock.Reserve("pot"));
    IllegalStateException thrown = assertThrows(IllegalStateException.class,
        () -> run(asked.flatMap(ok -> pure(1)), refusingPots()));
    assertEquals(List.of(), places(thrown));
  }

  @Test
  void aPlaceNotOfTheFormIsSaidAsItIs() {
    IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> run(Comp.bind(
        Fx.<Boolean, Stock, Stock>perform(new Stock.Reserve("pot")), ok -> pure(1), "after the cart"),
        refusingPots()));
    assertEquals(List.of("?.after the cart(Unknown Source)"), places(thrown));
  }
}
