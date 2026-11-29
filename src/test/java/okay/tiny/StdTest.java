package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The usual effects under their handlers; and that the order of two handlers is the order of two monads. */
class StdTest {
  // The effects of this test, each said of one of Std's templates: a line.

  interface Count { State<Integer, Count> state = State.of(Count.class); }

  interface Other { State<Integer, Other> state = State.of(Other.class); }

  interface Steps { State<Long, Steps> state = State.of(Steps.class); }

  interface Note { State<String, Note> state = State.of(Note.class); }

  interface Odd { Fail<String, Odd> fail = Fail.of(Odd.class); }

  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  interface Given { Env<Integer, Given> env = Env.of(Given.class); }

  static <R extends Count> Comp<String, R> counted() {
    return Count.state.update(n -> n + 1).flatMap(x -> Count.state.update(n -> n * 10))
        .flatMap(x -> Count.state.get()).map(n -> "at " + n);
  }

  @Test
  void aState() {
    assertEquals(new Final<>(10, "at 10"),
        run(Fx.<Final<Integer, String>>top().handler(Count.state.from(0)).handle(counted())));
  }

  static <R extends Odd> Comp<Integer, R> half(int n) {
    return n % 2 == 0 ? pure(n / 2) : Odd.fail.with("odd: " + n);
  }

  @Test
  void aFailure() {
    assertEquals(Optional.of(2), run(Fx.<Optional<Integer>>top().handler(Odd.fail.option()).handle(half(4))));
    assertEquals(Optional.empty(), run(Fx.<Optional<Integer>>top().handler(Odd.fail.option()).handle(half(3))));
    assertEquals(new Result.Ok<String, Integer>(2),
        run(Fx.<Result<String, Integer>>top().handler(Odd.fail.result()).handle(half(4))));
    assertEquals(new Result.Failed<String, Integer>("odd: 3"),
        run(Fx.<Result<String, Integer>>top().handler(Odd.fail.result()).handle(half(3))));
  }

  static <R extends Log & Given> Comp<Integer, R> doubled() {
    return Given.env.ask().flatMap(n -> Log.emit.tell("asked " + n)
        .flatMap(x -> Log.emit.tell("doubling")).map(x -> n * 2));
  }

  @Test
  void somethingToldAndSomethingGiven() {
    assertEquals(new Told<>(List.of("asked 21", "doubling"), 42),
        run(Fx.<Told<String, Integer>>top().handler(Given.env.given(21)).handler(Log.emit.told()).handle(doubled())));
  }

  static <R extends Log> Comp<Integer, R> telling(int from, int until) {
    return from == until ? pure(until) : Log.emit.tell("" + from).flatMap(told -> telling(from + 1, until));
  }

  /** One more told is one object more, not a copy of all that was told: 300 000 of them, in their order. */
  @Test
  void whatIsToldIsNotCopiedAtEveryTell() {
    Told<String, Integer> told = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
        java.time.Duration.ofSeconds(20),
        () -> run(Fx.<Told<String, Integer>>top().handler(Log.emit.told()).handle(telling(0, 300_000))));
    assertEquals(300_000, told.items().size());
    assertEquals(List.of("0", "1", "2"), told.items().subList(0, 3));
    assertEquals("299999", told.items().get(299_999));
  }

  static <R extends Log & Choice> Comp<Integer, R> toldOnEachWay() {
    return Log.emit.<R>tell("before").flatMap(told -> choose(List.of(1, 2)))
        .flatMap(n -> Log.emit.<R>tell("way " + n).map(told -> n));
  }

  /** And each way of a rest gone on with twice has told its own. */
  @Test
  void whatIsToldOnEachWayIsThatWaysOwn() {
    assertEquals(List.of(new Told<>(List.of("before", "way 1"), 1), new Told<>(List.of("before", "way 2"), 2)),
        run(Fx.<List<Told<String, Integer>>>top().handler(all()).handler(Log.emit.told())
            .handle(toldOnEachWay())));
  }

  static <R extends Count> Comp<Integer, R> changing() {
    return Count.state.<R>update(n -> n + 1).flatMap(x -> Count.state.<R>put(10))
        .flatMap(x -> Count.state.<R>update(n -> n * 2)).flatMap(x -> Count.state.get());
  }

  /**
   * A handler put nearer the program than the state's own sees every change: the state before it and after.
   * It answers nothing itself — the state is the outer handler's, as its last value shows.
   */
  @Test
  void everyChangeOfAStateIsSeenWithTheStateBeforeAndAfter() {
    var seen = new java.util.ArrayList<String>();
    Final<Integer, Integer> ended = run(Fx.<Final<Integer, Integer>>top().handler(Count.state.from(0))
        .handler(Count.state.seen((before, after) -> seen.add(before + " -> " + after)))
        .handle(changing()));
    assertEquals(new Final<>(20, 20), ended);
    assertEquals(List.of("0 -> 1", "1 -> 10", "10 -> 20"), seen);
  }

  /** And where a rest is gone on with twice, each way's changes are seen: a state inside the choice is each way's. */
  @Test
  void theChangesOfEachWayAreSeen() {
    var seen = new java.util.ArrayList<String>();
    Comp<Integer, Object> ways = Fx.<List<Final<Integer, Integer>>>top().handler(all())
        .handler(Count.state.from(0))
        .handler(Count.state.seen((before, after) -> seen.add(before + " -> " + after)))
        .handle(countedWay())
        .map(List::size);
    assertEquals(2, run(ways));
    assertEquals(List.of("0 -> 1", "0 -> 1"), seen);
  }

  @Test
  void everyWay() {
    Comp<String, Choice> pairs = choose(List.of("a", "b")).flatMap(letter ->
        choose(List.of(1, 2)).map(digit -> letter + digit));
    assertEquals(List.of("a1", "a2", "b1", "b2"), run(Fx.<List<String>>top().handler(all()).handle(pairs)));
  }

  static <R extends Count & Odd> Comp<String, R> countThenFail() {
    return Count.state.update(n -> n + 1).flatMap(x -> Odd.fail.with("no"));
  }

  /** The failure inside the state: the state is kept. The state inside the failure: it is lost with the part. */
  @Test
  void theOrderOfTwoHandlersIsTheOrderOfTwoMonads() {
    Final<Integer, Result<String, String>> kept =
        run(Fx.<Final<Integer, Result<String, String>>>top().handler(Count.state.from(0)).handler(Odd.fail.result())
            .handle(countThenFail()));
    assertEquals(new Final<>(1, new Result.Failed<String, String>("no")), kept);
    Result<String, Final<Integer, String>> lost =
        run(Fx.<Result<String, Final<Integer, String>>>top().handler(Odd.fail.result()).handler(Count.state.from(0))
            .handle(countThenFail()));
    assertEquals(new Result.Failed<String, Final<Integer, String>>("no"), lost);
  }

  /** A state inside a choice is one for each way; outside it, one through them all. */
  @Test
  void aStateAndAChoice() {
    Comp<Integer, Object> each = Fx.<List<Final<Integer, Integer>>>top().handler(all()).handler(Count.state.from(0))
        .handle(countedWay())
        .map(ways -> ways.stream().mapToInt(Final::state).sum());
    assertEquals(2, run(each));                                              // 1 and 1
    Comp<Integer, Object> through = Fx.<Final<Integer, List<Integer>>>top().handler(Count.state.from(0)).handler(all())
        .handle(countedWay())
        .map(Final::state);
    assertEquals(2, run(through));                                           // 1, then 2
  }

  static <R extends Count & Choice> Comp<Integer, R> countedWay() {
    return choose(List.of(true, false)).flatMap(way -> Count.state.update(n -> n + 1))
        .flatMap(x -> Count.state.get());
  }

  // ---- the usual shapes of a program

  static <R extends Count & Log> Comp<Integer, R> basket(List<String> items) {
    return forEach(items, StdTest::<R>take)
        .flatMap(x -> Count.state.get())
        .flatMap(sum -> when(sum > 5, Log.emit.tell("heavy")).map(x -> sum));
  }

  static <R extends Count & Log> Comp<Void, R> take(String item) {
    return zip(Log.emit.tell("took " + item), Count.state.update(n -> n + item.length()), (told, counted) -> null);
  }

  @Test
  void aLoopAndAnIf() {
    assertEquals(new Told<>(List.of("took tea", "took cup", "heavy"), new Final<>(6, 6)),
        run(Fx.<Told<String, Final<Integer, Integer>>>top().handler(Log.emit.told()).handler(Count.state.from(0))
            .handle(basket(List.of("tea", "cup")))));
    assertEquals(new Told<>(List.of("took tea"), new Final<>(3, 3)),
        run(Fx.<Told<String, Final<Integer, Integer>>>top().handler(Log.emit.told()).handler(Count.state.from(0))
            .handle(basket(List.of("tea")))));
  }

  /** The body's row may be less than the whole's: one that only tells, in a program that also has a state. */
  static <R extends Log> Comp<Integer, R> length(String word) {
    return Log.emit.tell(word).map(x -> word.length());
  }

  static <R extends Count & Log> Comp<String, R> lengths(List<String> words) {
    return zip(collect(words, StdTest::length), total(words), (each, sum) -> each + " = " + sum);
  }

  static <R extends Count> Comp<Integer, R> total(List<String> words) {
    return Std.<String, Integer, R>fold(words, 0, (sum, word) -> pure(sum + word.length()))
        .flatMap(sum -> Count.state.put(sum).map(x -> sum));
  }

  @Test
  void whatEachGaveAndAStateCarriedThrough() {
    assertEquals(new Told<>(List.of("tea", "cup"), new Final<>(6, "[3, 3] = 6")),
        run(Fx.<Told<String, Final<Integer, String>>>top().handler(Log.emit.told()).handler(Count.state.from(0))
            .handle(lengths(List.of("tea", "cup")))));
  }

  @Test
  void oneThenTheOtherAndAValueOfBoth() {
    Comp<String, Given> both = zip(Given.env.ask(), pure("x"),
        (n, word) -> word + n);
    assertEquals("x7", run(Fx.<String>top().handler(Given.env.given(7)).handle(both)));
  }

  /** Nothing of a body is run when the program is made; and a long loop takes no stack. */
  @Test
  void aLoopIsAProgramAndTakesNoStack() {
    var made = new java.util.ArrayList<Integer>();
    Comp<Integer, Count> counting = iterate(0, n -> n < 200_000, n -> {
      made.add(n);
      return Count.state.update(count -> count + 1).map(x -> n + 1);
    });
    assertEquals(List.of(), made);
    assertEquals(new Final<>(200_000, 200_000), run(Fx.<Final<Integer, Integer>>top().handler(Count.state.from(0))
        .handle(counting)));

    List<Integer> many = java.util.stream.IntStream.range(0, 200_000).boxed().toList();
    Comp<List<Integer>, Object> doubled = collect(many, n -> pure(n * 2));
    assertEquals(399_998, run(doubled).get(199_999));
  }

  /** A loop under a rest gone on with twice: each way goes through the items from where it was, with its own. */
  @Test
  void aLoopInEveryWay() {
    Comp<List<String>, Choice> words = collect(List.of("a", "b"),
        letter -> choose(List.of(1, 2)).map(digit -> letter + digit));
    assertEquals(List.of(List.of("a1", "b1"), List.of("a1", "b2"), List.of("a2", "b1"), List.of("a2", "b2")),
        run(Fx.<List<List<String>>>top().handler(all()).handle(words)));
  }

  // ---- tail calls: a call that is the last thing a function of flatMap does is a step of the machine

  static <R extends Steps> Comp<Boolean, R> even(long n) {
    return n == 0 ? pure(true) : Steps.state.update(count -> count + 1).flatMap(x -> odd(n - 1));
  }

  static <R extends Steps> Comp<Boolean, R> odd(long n) {
    return n == 0 ? pure(false) : Steps.state.update(count -> count + 1).flatMap(x -> even(n - 1));
  }

  static <R> Comp<Boolean, R> evenAsking(long n) { return n == 0 ? pure(true) : defer(() -> oddAsking(n - 1)); }

  static <R> Comp<Boolean, R> oddAsking(long n) { return n == 0 ? pure(false) : defer(() -> evenAsking(n - 1)); }

  /** Two functions that call each other, five million times: neither the stack (256k) nor the heap (64m) grows. */
  @Test
  void aTailCallBetweenTwoFunctionsTakesNeitherStackNorHeap() {
    assertEquals(new Final<>(5_000_000L, true),
        run(Fx.<Final<Long, Boolean>>top().handler(Steps.state.from(0L)).handle(even(5_000_000))));
    assertEquals(false, run(StdTest.<Object>evenAsking(5_000_001)));
  }

  // ---- each effect said of a template is a type of its own

  /** A method that knows nothing of its part's row puts a state of its own around the part, and uses it. */
  static <A, R> Comp<Final<String, A>, R> noted(Comp<A, R> part) {
    return Fx.<R, Final<String, A>>row().handler(Note.state.from(""))
        .handle(part.flatMap(a -> Note.state.put("gave " + a).map(done -> a)));
  }

  /**
   * The part has a state too, of another type, to be answered outside. The state `noted` put is between them,
   * and is another effect: it never sees the part's operations. (Were both one effect State, told apart only
   * by a type argument, it would answer the part's with a String for an Integer.)
   */
  @Test
  void aStatePutAroundAPartDoesNotAnswerThePartsOwn() {
    assertEquals(new Final<>(10, new Final<>("gave at 10", "at 10")),
        run(Fx.<Final<Integer, Final<String, String>>>top().handler(Count.state.from(0))
            .handle(noted(StdTest.<Count>counted()))));
  }

  static <R extends Count & Other> Comp<Integer, R> both() {
    return Count.state.update(n -> n + 1).flatMap(x -> Other.state.update(n -> n + 10))
        .flatMap(x -> zip(Count.state.get(), Other.state.get(), (a, b) -> a * 100 + b));
  }

  /** Two states of one type: two effects, two types in the row, and javac wants a handler of each. */
  @Test
  void twoStatesOfOneType() {
    assertEquals(new Final<>(1, new Final<>(10, 110)),
        run(Fx.<Final<Integer, Final<Integer, Integer>>>top().handler(Count.state.from(0))
            .handler(Other.state.from(0)).handle(both())));
  }

  interface Twice {
    State<Integer, Twice> one = State.of(Twice.class);
    State<String, Twice> other = State.of(Twice.class);
  }

  /**
   * A template said twice for one class is two effects that javac takes for one: the handler of one does not
   * answer the other — which is of another type — and the other is left with no handler.
   */
  @Test
  void aTemplateSaidTwiceForOneClassIsTwoEffects() {
    Comp<String, Twice> asksTheOther = Twice.other.get();
    IllegalStateException left = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
        () -> run(Fx.<Final<Integer, String>>top().handler(Twice.one.from(0)).handle(asksTheOther)));
    assertEquals("no handler for Get[of=Twice]", left.getMessage());
  }

  // ---- a handler put inside a function answers the program the function is given, too. A handler is found by
  // its effect, and the row R of `Comp<A, R>` is whatever the caller says: where that has Count, the program's
  // Count is answered here, by the nearest — not by the caller's handler. So such a function handles an effect of
  // its own, one a caller cannot name.

  /** A counter of its own around a program it is given — said of an effect anyone can ask. */
  static <A, R> Comp<Final<Integer, A>, R> withACounter(Comp<A, R> program) {
    return Fx.<R, Final<Integer, A>>row().handler(Count.state.from(0)).handle(program);
  }

  private interface Mine { State<Integer, Mine> state = State.of(Mine.class); }

  /** The same, of an effect only this function can ask. */
  static <A, R> Comp<Final<Integer, A>, R> withACounterOfItsOwn(Comp<A, R> program) {
    return Fx.<R, Final<Integer, A>>row().handler(Mine.state.from(0)).handle(program);
  }

  static <R extends Count> Comp<Integer, R> counts() {
    return Count.state.update(n -> n + 1).flatMap(x -> Count.state.get());
  }

  @Test
  void aHandlerInsideAFunctionAnswersTheProgramItIsGiven() {
    // the caller's counter is at 100; the function's own, of the same effect, is nearer: it answers, from 0
    Final<Integer, Final<Integer, Integer>> taken = run(Fx.<Final<Integer, Final<Integer, Integer>>>top()
        .handler(Count.state.from(100)).handle(withACounter(StdTest.<Count>counts())));
    assertEquals(new Final<>(100, new Final<>(1, 1)), taken);

    // of an effect of its own, the program's Count goes past it to the caller's
    Final<Integer, Final<Integer, Integer>> passed = run(Fx.<Final<Integer, Final<Integer, Integer>>>top()
        .handler(Count.state.from(100)).handle(withACounterOfItsOwn(StdTest.<Count>counts())));
    assertEquals(new Final<>(101, new Final<>(0, 101)), passed);
  }

  // ---- handlers that leave the part's type as it is: at an entry point the whole gives what the program gives,
  // and nothing is named but that

  static <R extends Count & Log & Odd> Comp<Integer, R> sold(int qty) {
    return Count.state.update(n -> n + qty).flatMap(x -> Log.emit.tell("sold " + qty))
        .flatMap(x -> qty % 2 == 1 ? Odd.fail.with("odd: " + qty) : Count.state.get());
  }

  @Test
  void handlersThatLeaveThePartsTypeAsItIs() {
    List<String> log = new ArrayList<>();
    int sum = run(Fx.<Integer>top().handler(Odd.fail.orElse(why -> -1)).handler(Log.emit.to(log::add))
        .handler(Count.state.local(10)).handle(sold(4)));
    assertEquals(14, sum);
    assertEquals(List.of("sold 4"), log);

    // failed: what orElse makes of the error; what was told before it has gone to the sink
    assertEquals(-1, run(Fx.<Integer>top().handler(Odd.fail.orElse(why -> -1)).handler(Log.emit.to(log::add))
        .handler(Count.state.local(10)).handle(sold(3))));
    assertEquals(List.of("sold 4", "sold 3"), log);

    // or an exception, at the edge — and what was to be closed is closed
    List<String> closed = new ArrayList<>();
    IllegalStateException thrown = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
        () -> run(Fx.<Integer>top().handler(Odd.fail.orThrow(IllegalStateException::new))
            .handler(Log.emit.to(log::add)).handler(Count.state.local(0))
            .handle(ensuring(sold(5), () -> closed.add("closed")))));
    assertEquals("odd: 5", thrown.getMessage());
    assertEquals(List.of("closed"), closed);
  }
}
