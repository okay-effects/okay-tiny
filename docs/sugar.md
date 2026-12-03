# Sugar, if you want it

An effect is written as it always is — a sealed interface, a record for each operation — and asked with
`perform(new ..)`, handled with `handling` and `answer`. `okay-tiny-sugar` writes the words around it for you:
mark the effect `@Effect`, and an annotation processor generates, beside it, a function for each operation and
its port as a plain interface. That is all it does. It is optional effect by effect: an effect not marked is as it
was, a marked one may still be asked and handled by hand, and nothing of the sugar is there at run time — the
generated source is ordinary `okay.tiny.Fx`, in `build/generated/sources`, to read and to step through. Every
example here is a test: `sugar/src/test` (`PaymentsTest`; `RefusedTest` for what is refused).

## Using it

```kotlin
dependencies {
    compileOnly("io.github.okay-effects:okay-tiny-sugar:0.1.0")
    annotationProcessor("io.github.okay-effects:okay-tiny-sugar:0.1.0")   // javac runs no processor it is not told of
}
```

What it generates compiles under `-Xlint:all -Werror`. With a processor on, javac also tells of every other
annotation no processor claims (`-Xlint:processing`) — JUnit's `@Test`, Spring's — as it does for any processor;
a build that is `-Werror` on that says `-Xlint:-processing`.

## An effect, marked

The ports of [ports and adapters](ports-and-adapters.md), as effects:

```java
@Effect
sealed interface Bank {
  record Balance(String account) implements Bank, Op<Long, Bank> {}
  record Move(String from, String to, long amount) implements Bank, Op<Void, Bank> {}
}
@Effect
sealed interface Time {
  record Now() implements Time, Op<Long, Time> {}
}
@Effect
sealed interface Refuse {
  record Because<T>(String why) implements Refuse, Op<T, Refuse> {}       // of any answer: who asks does not go on
}
```

Beside each, `BankOps`, `TimeOps`, `RefuseOps`:

| generated | is |
|---|---|
| `BankOps.balance(account)` | `perform(new Bank.Balance(account))`: a `Comp<Long, R>` of any row `R extends Bank` |
| `BankOps.move(from, to, amount)` | `perform(new Bank.Move(from, to, amount))`: a `Comp<Void, R>` |
| `interface BankOps.Port { long balance(String account); void move(String from, String to, long amount); }` | the port: a method for each operation, its value the answer — a box is its primitive, `Void` is `void` |
| `BankOps.answeredBy(port)` | the handler that only answers, each operation by the port's method |

## The use case

```java
import static okay.tiny.sugar.BankOps.*;   // and TimeOps.*, RefuseOps.*

static <R extends Refuse> Comp<Void, R> require(boolean holds, String why) {
  return holds ? pure(null) : because(why);
}

static <R extends Bank & Time & Refuse> Comp<Receipt, R> pay(String from, String to, long amount) {
  return Payments.<R>require(amount > 0, "amount")
      .flatMap(ok -> balance(from))
      .flatMap(balance -> require(balance >= amount, "insufficient funds"))
      .flatMap(ok -> move(from, to, amount))
      .flatMap(moved -> now())
      .map(at -> new Receipt(from, to, amount, at));
}
```

The same program as by hand, its type the same; only `perform(new Bank.Balance(from))` reads `balance(from)`.

## The adapters

An adapter is a class that implements the port; a port of one method is a lambda:

```java
final class Accounts implements BankOps.Port {
  public long balance(String account) { .. }
  public void move(String from, String to, long amount) { .. }
}

Receipt receipt = run(Has.<Receipt>top()
    .then(p -> BankOps.put(p, BankOps.answeredBy(accounts)))
    .then(p -> TimeOps.put(p, TimeOps.answeredBy(() -> clock.millis())))
    .then(p -> RefuseOps.put(p, RefuseOps.answeredBy(new RefuseOps.Port() {
      public <T> T because(String why) { throw new Refused(why); }
    })))
    .handle(pay("ann", "bob", 30)));
```

An operation of any answer — `Because<T>` — is a generic method of the port, which an implementation can only
answer by throwing. Where it is to be a value instead, its handler is written by hand, over the same records:

```java
static <R> Handler<Refuse, Receipt, Receipt, R> refusedAsAReceipt() {
  return handling(Refuse.class, op -> switch (op) {
    case Refuse.Because<?> b -> on(b, (s, k) -> pure(new Receipt("refused: " + b.why(), "", 0, -1)));
  });
}
```

So is every handler that needs the rest of the program, a state or its own result: `answeredBy` is the one
handler generated, the one that only answers.

## Put so that javac alone checks the rows

Each marked effect is given `put` too, the function of guide 4: any handler of it, put among those of a `Has`, so
that javac alone refuses a run whose program asks what no handler answers. An effect said of a
template of `Std` has no records, and may be marked as well: it is given `put` alone (`HasPutsTest`):

```java
@Effect interface Count { State<Integer, Count> state = State.of(Count.class); }
@Effect interface Log { Emit<String, Log> emit = Emit.of(Log.class); }
@Effect sealed interface Clock { record Now() implements Clock, Op<Long, Clock> {} }

String said = run(Has.<String>top().then(p -> ClockOps.put(p, ClockOps.answeredBy(() -> 7L)))
    .then(p -> LogOps.put(p, Log.emit.to(log::add))).then(p -> CountOps.put(p, Count.state.local(3)))
    .handle(stamped()));                                   // "3@7"; leave out a put, and javac refuses it
```

The handler's clauses ask what is put around it: a handler generic in its row, `<B, R extends Clock>`, is put only
inside a clock. Where an operation is named `put`, the function is `putHandler`.

## What it does not do

- It does not change what an effect is, nor any word of `Fx`: the generated functions call `perform`, the
  generated handler `handling` and `answer`.
- An effect with type parameters is refused: a template of effects is said as `Std`'s are, with its own words.
- It refuses, each with its reason: what is neither a sealed interface nor an interface with no method (an effect
  said of a template), an effect with no record that is its operation, a record that says it is an operation of
  another effect.
- The name of a function is the record's, its first letter small (`Balance` → `balance`); a name that is a word of
  Java gets `_` (`New` → `new_`).
