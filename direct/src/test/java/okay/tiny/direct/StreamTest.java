package okay.tiny.direct;

import static okay.tiny.direct.Do.$;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** A @Direct method of Stream: each $ of a stream or a list a choice, and the stream it gives read when it is read. */
class StreamTest {
  @Direct static Stream<String> pairs(AtomicInteger ran) {
    String letter = $(Stream.of("a", "b", "c"));
    int digit = $(List.of(1, 2));
    ran.incrementAndGet();
    return Stream.of(letter + digit);
  }

  @Test
  void everyWayInOrder() {
    assertEquals(List.of("a1", "a2", "b1", "b2", "c1", "c2"), pairs(new AtomicInteger()).toList());
  }

  @Test
  void aWayIsRunWhenTheStreamGetsToIt() {
    AtomicInteger ran = new AtomicInteger();
    Stream<String> ways = pairs(ran);
    assertEquals(0, ran.get());
    assertEquals(Optional.of("a1"), ways.findFirst());
    assertEquals(1, ran.get());
  }

  @Direct static Stream<Integer> evens(List<Integer> items) {
    int n = $(items);
    if (n % 2 != 0) return Stream.empty();
    return Stream.of(n);
  }

  @Test
  void aWayWithNoValue() {
    assertEquals(List.of(2, 4), evens(List.of(1, 2, 3, 4)).toList());
  }
}
