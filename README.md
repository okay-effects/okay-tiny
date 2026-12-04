# okay-tiny

Algebraic effects for Java 21 in two files: [`Fx.java`](src/main/java/okay/tiny/Fx.java), the kernel, and
[`Has.java`](src/main/java/okay/tiny/Has.java), how handlers are put — no dependency, no threads, no reflection, no
bytecode tricks. They are meant to be read in an hour and copied into a code base that will not take a library.

A program asks operations and does nothing else to the world. A handler says what each operation means. The
program's type says what it may ask, and javac refuses a program whose effects are not all handled.

```java
import static okay.tiny.Fx.*;

// an effect: a sealed interface; each operation a record that says the type of its answer and its effect
sealed interface Stock {
  record Reserve(String sku, int qty) implements Stock, Op<Boolean, Stock> {}
}
sealed interface Refusal {
  record Invalid(String field, String why) implements Refusal, Op<Void, Refusal> {}
}

// a program: its type says what it gives and what it may ask
static <R extends Stock & Refusal> Comp<Order, R> place(Cart cart) {
  return perform(new Stock.Reserve(cart.sku(), cart.qty())).flatMap(ok ->
      ok ? pure(new Order(cart))
          : perform(new Refusal.Invalid(cart.sku(), "out of stock")).map(x -> new Order(cart)));
}

// a handler that only answers
static <B, R> Handler<Stock, B, B, R> stock(Map<String, Integer> left) {
  return handling(Stock.class, op -> switch (op) {
    case Stock.Reserve r -> answer(r, left.getOrDefault(r.sku(), 0) >= r.qty());
  });
}

// a handler is a fold: a state, what it gives where the part ends, and a clause for each operation
static <A, R> Handler<Refusal, A, Optional<A>, R> trying() {
  return folding(Refusal.class, null, (s, a) -> Optional.of(a), op -> switch (op) {
    case Refusal.Invalid i -> on(i, (s, k) -> pure(Optional.empty()));       // the rest is left
  });
}

// one function an effect, apart from it, puts any handler of it (okay-tiny-sugar writes it for an @Effect)
@SuppressWarnings("unchecked")
static <R, P, M extends P, X, A, B> Has<R, M, ? extends Stock, X, B> putStock(Has<R, P, M, A, B> in,
    Handler<Stock, X, A, M> h) {
  return (Has<R, M, ? extends Stock, X, B>) Has.put(in, h);
}
// .. and putRefusal, the same

// the handlers are put once, at the entry point: javac alone refuses one forgotten, and a program that asks more
Optional<Order> o = run(Has.<Optional<Order>>top().then(p -> putRefusal(p, trying()))
    .then(p -> putStock(p, stock(left))).handle(place(cart)));
```

Around a part of a program, inside it, handlers are put by `Has.<R, B>row().then(p -> putStock(p, h))..handle(part)`:
a program again, that asks `R` (guide 8). An application keeps its handlers once, named, and an entry point is
`shop.run(place(cart))` (`Has.Named`, guide 12).

## Install

```kotlin
repositories { maven("https://okay-effects.github.io/okay-tiny/maven") }
dependencies {
  implementation("io.github.okay-effects:okay-tiny:0.1.0")
  annotationProcessor("io.github.okay-effects:okay-tiny-check:0.1.0")   // plain words, below; optional
}
```

```xml
<repository><id>okay-tiny</id><url>https://okay-effects.github.io/okay-tiny/maven</url></repository>

<dependency>
  <groupId>io.github.okay-effects</groupId><artifactId>okay-tiny</artifactId><version>0.1.0</version>
</dependency>
<!-- maven-compiler-plugin: <annotationProcessorPaths><path>io.github.okay-effects:okay-tiny-check:0.1.0</path> -->
```

javac alone refuses a program whose effects are not all handled. Its words are of inference variables and
captures; `okay-tiny-check`, an annotation processor on javac's public API, says beside them which effect is left
and where — `okay-tiny: place(cart) asks Clock, which no handler put answers`. It refuses nothing javac compiles.
Direct style brings it with it. With annotation processing on, `-Xlint:processing` warns of annotations no
processor claims (JUnit's): under `-Werror`, add `-Xlint:-processing`.

Java 21, no dependency, the module `okay.tiny`; it goes into a GraalVM native image as it is. Or copy `Fx.java` and
`Has.java` into one package of your code base: they are made to be read and owned. `Std.java` is a third, with the
usual effects; `Async.java` a fourth: asynchrony, for a program that waits; `Control.java` a fifth, if you want it:
a shift that changes the type of its delimiter's answer (answer-type modification: printf's holes, typed
formatters). Two artifacts more, each depending on this one alone:
`okay-tiny-direct` ([direct style](docs/direct.md), a plugin of javac) and `okay-tiny-spring` ([in a Spring Boot
service](docs/spring.md): a transaction around a part of a program, the operations in a log and the metrics;
Spring's own PetClinic on okay-tiny, its tests unchanged:
[okay-tiny-petclinic](https://github.com/okay-effects/okay-tiny-petclinic)).
And one that is only sugar, if you want it: `okay-tiny-sugar` ([sugar](docs/sugar.md), an annotation processor —
an effect marked `@Effect` gets a function for each operation and its port as a plain interface).

## The whole of it

| | |
|---|---|
| `Op<A, F>` | an operation: data; `A` is the type of its answer, `F` its effect |
| `Comp<A, R>` | a program: data; `A` is what it gives, `R` the effects it may ask — `<R extends Stock & Clock>` |
| `pure(a)`, `perform(op)`, `flatMap`, `map` | the ways to make one |
| `folding(Effect.class, state, ret, op -> switch (op) { .. })` | a handler: a fold of the part it is around |
| `on(op, (state, k) -> ..)` | a clause: `k.apply(answer, nextState)` goes on with the rest — once, twice, or never |
| `answer(op, value)` | the usual clause: answered where it is asked |
| `leave(value)` | a clause for any operation of the effect: the part is left, with the value |
| `handling(Effect.class, op -> switch (op) { .. })` | a handler with no state that gives what its part gives |
| `ensuring(part, after)` | `after` runs when the part ends: with a value, left by a clause, or by an exception |
| `catching(part, E.class, e -> program)` | where the part throws an `E`, the program of it goes on in its place |
| `Monads.from(optional \| list \| stream \| future)` | a monad as its effect, anywhere; `reflect` / `reify`: any monad as the base |
| `Has.<R, B>row().then(p -> putOuter(p, outer)).then(p -> putInner(p, inner)).handle(part)` | handlers around a part of a program, the outermost first, each put by a function of its effect; `B` is what the whole gives, the row `R` is left |
| `Has.<B>top().then(..).handle(program)` | around the whole program: nothing is left, and `run` takes it |
| `Has.as(p, Shop::new)`, `shop.run(program)` | handlers kept once, by a class that names its effects (`Shop<V extends Stock & Clock> extends Has.Named<V>`); made anew for each run |
| `run(program)`, `run(program, see)` | runs it; `see` is given every operation asked, as data, before it is answered |

What javac refuses: an operation the row does not have, an effect left without a handler, a handler that leaves
out an operation of its effect, an answer or a next state of another type, a handler that asks an effect that
is not put, or does not stay, around it. `src/test/negative` has a program for each, and `NegativeTest` checks that each is
refused for its own reason.

What a handler can do with the rest of its part, `k`: go on with it (an answer), leave it (the part gives the
handler's own value: an `Optional`, a failure), go on with it more than once (every way of a choice — the rest is
a value, never replayed). Its state is a value too: a rest gone on with twice has two.

## The usual effects

[`Std.java`](src/main/java/okay/tiny/Std.java), 148 lines of code beside the kernel and written only with what it
gives: each effect with the handler that is its monad. Asynchrony is a file of its own,
[`Async.java`](src/main/java/okay/tiny/Async.java): `import static okay.tiny.Async.*;`.

A state, a failure, something told and something given are **templates** of effects. An application says an
effect of its own of one, in a line:

```java
interface Count { State<Integer, Count> state = State.of(Count.class); }
```

```java
static <R extends Count> Comp<String, R> counted() {
  return Count.state.update(n -> n + 1).flatMap(x -> Count.state.get()).map(n -> "at " + n);
}

run(Has.<Final<Integer, String>>top().then(p -> putCount(p, Count.state.from(0))).handle(counted()));
```

| Template | An effect said of it asks | Its handlers | The part gives |
|---|---|---|---|
| `State<S, F>` | `.get()`, `.put(s)`, `.update(f)` | `.from(initial)`; `.local(initial)` | `Final<S, A>`: the last state and the value; `A` |
| `Fail<E, F>` | `.with(error)` | `.option()`, `.result()`; `.orElse(f)`, `.orThrow(f)` | `Optional<A>`; `Result<E, A>`; `A` |
| `Emit<T, F>` | `.tell(item)` | `.told()`; `.to(sink)` | `Told<T, A>`: what was told and the value; `A` |
| `Env<E, F>` | `.ask()` | `.given(value)` | `A` |

`Count` is an effect: it is in a row as any other, javac wants its handler, two states of two types are two
types, and a handler of one never sees an operation of the other. Two effects have no type argument and are
used as they are:

| Effect | Asked with | Handler | The part gives |
|---|---|---|---|
| `Choice` | `choose(options)` | `all()`; `Choice.stream()` | `List<A>`: every way; `Stream<A>`: a way run as it is read (`findFirst` ends a search) |
| `Async` | `await(work)`, `await(all(works))` | `blocking()`; or `start(program, done)` | `A`; nothing: `done` is called |

And the usual shapes of a program, so that a loop is not a recursion each time: `forEach`, `collect`, `fold`,
`iterate`, `when`, `zip`.

The order of two handlers is the order of two monads (`StdTest`): a failure inside a state keeps the state,
`Final<S, Result<E, A>>`; a state inside a failure is lost with the part, `Result<E, Final<S, A>>`.

## Documentation

| | |
|---|---|
| [The guide](docs/guide.md) | from nothing to an application, in order; every example is a test |
| [From ports and adapters](docs/ports-and-adapters.md) | a service with interfaces and injection, moved in four steps |
| [Asynchrony as an effect](docs/async.md) | one program, a handler that waits and one that does not |
| [Direct style](docs/direct.md) | a method written as plain Java with `$(program)`, rewritten into the chain by a plugin of javac |
| [In a Spring Boot service](docs/spring.md) | beans, a database, Spring's transactions, a controller — a sample that runs |
| [Sugar, if you want it](docs/sugar.md) | `@Effect`: a function for each operation, the port as a plain interface — optional, generated |
| [Two proposals for Java](docs/proposals/README.md) | drafts: generic patterns (GADTs), monadic statements (`x <- p;`) — what the language would need |
| [Reference](docs/reference.md) | every type and word, what javac refuses, what it costs |
| [The machine](docs/machine.md) | for reviewing `Fx.java` |
| [The design, and why](DESIGN.md) | the decisions, and what was tried and left |
| [For coding agents](AGENTS.md) | the model on one page |

## Build

```
./gradlew test                        # scenarios, the docs' examples, 25 refusals, the TCK; the plugin; Spring
./gradlew jmh                         # ns an operation (JMH)
./gradlew jmh -Pbench=StateBench.counter
```

Java 21. The tests run with `-Xss256k -Xmx64m`: the machine is a loop, and a program of a million steps takes
neither stack nor heap.

## Why it is as it is

[DESIGN.md](DESIGN.md): the decisions, the facts of Java that shaped them, what was tried and left, and the cost
of each operation.

## Its place

okay-tiny is a branch of the [okay-effects](https://github.com/okay-effects) family, apart from its canon: the
same idea — operations as data, handlers that answer them, the row in the type — in the least form that Java 21
can check. [okay-java](https://github.com/okay-effects/okay-java) is the full library (Java 25: rows of places,
direct style, sets of operations, sensitive operations under audit).

Apache License 2.0.
