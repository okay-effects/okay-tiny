package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import okay.tiny.Fx;
import org.junit.jupiter.api.Test;

/**
 * A failure in a program of direct style says where in it the program was: the places of its $, the one that
 * asked last first, out through the methods that called it — as the stack trace of the Fx.Where added to it.
 */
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

  @Direct static <R extends Stock> Comp<Integer, R> line(String sku) {
    boolean ok = $(perform(new Stock.Reserve(sku)));                    // where:asked
    return pure(ok ? 1 : 0);
  }

  @Direct static <R extends Stock> Comp<Integer, R> order() {
    int tea = $(line("tea"));
    int pot = $(line("pot"));                                          // where:called
    return pure(tea + pot);
  }

  @Direct static <R extends Stock> Comp<Integer, R> orders(int n) {
    int done = 0;
    for (int i = 0; i < n; i++) done += $(order());                     // where:loop
    return pure(done);
  }

  /** The line of this file that has the mark. */
  static int lineOf(String mark) throws Exception {
    List<String> lines = Files.readAllLines(Path.of("src/test/java/okay/tiny/direct/WhereTest.java"));
    for (int i = 0; i < lines.size(); i++) if (lines.get(i).endsWith("// where:" + mark)) return i + 1;
    throw new AssertionError("no mark " + mark);
  }

  static List<String> places(Throwable thrown) {
    Fx.Where where = (Fx.Where) Arrays.stream(thrown.getSuppressed()).filter(Fx.Where.class::isInstance)
        .findFirst().orElseThrow();
    return Arrays.stream(where.getStackTrace()).map(StackTraceElement::toString).toList();
  }

  @Test
  void theOperationAskedAndTheMethodsItWasCalledFrom() throws Exception {
    IllegalStateException thrown = assertThrows(IllegalStateException.class,
        () -> run(order(), refusingPots()));
    assertEquals("no pot", thrown.getMessage());
    assertEquals(List.of(
        "okay.tiny.direct.WhereTest.line(WhereTest.java:" + lineOf("asked") + ")",
        "okay.tiny.direct.WhereTest.order(WhereTest.java:" + lineOf("called") + ")"), places(thrown));
  }

  @Test
  void throughALoop() throws Exception {
    IllegalStateException thrown = assertThrows(IllegalStateException.class,
        () -> run(orders(3), refusingPots()));
    List<String> places = places(thrown);
    assertEquals(List.of(
        "okay.tiny.direct.WhereTest.line(WhereTest.java:" + lineOf("asked") + ")",
        "okay.tiny.direct.WhereTest.order(WhereTest.java:" + lineOf("called") + ")"), places.subList(0, 2));
    assertEquals("okay.tiny.direct.WhereTest.orders(WhereTest.java:" + lineOf("loop") + ")", places.get(2));
  }
}
