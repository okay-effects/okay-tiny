# Two proposals for the Java language

Drafts, not submitted. What the language would need so that algebraic effects on a free monad — this library —
are written as plainly as any other Java: the least of it, and nothing for the VM.

| Draft | What it adds | Useful without effects |
|---|---|---|
| [Generic patterns](generic-patterns.md) | in a branch of a pattern, what the match proves about type variables (GADTs); and a name for a type argument the type does not tell (`case <X> Bind<X, A> b`) | every typed interpreter, every typed protocol |
| [Monadic statements](monadic-statements.md) | `long left <- balance(from);` — the rest of the block becomes the program that follows, with `if`, loops and mutable locals as in plain Java | `Optional`, futures, parsers, any type with `bind` and `pure` |

Each stands alone. Together they are the minimum: the first is what the handlers and the machine need, the second
what the programs need.

## One program, three ways

The running example of both drafts. The effects are records (with [the sugar](../sugar.md), each operation is also a
function: `balance(from)` for `perform(new Bank.Balance(from))`):

```java
sealed interface Bank {
  record Balance(String account) implements Bank, Op<Long, Bank> {}
  record Move(String from, String to, long amount) implements Bank, Op<Void, Bank> {}
}
sealed interface Time {
  record Now() implements Time, Op<Long, Time> {}
}
```

**Today, with the library alone** — a fold, and a chain in it. It compiles as it is (javac 21, `-Xlint:all
-Werror`), and needs no type argument written by hand:

```java
static <R extends Bank & Time> Comp<List<Receipt>, R> payAll(String from, Map<String, Long> to) {
  return fold(List.copyOf(to.entrySet()), List.<Receipt>of(), (paid, e) ->
      balance(from).flatMap(left -> left < e.getValue() ? pure(paid)
          : move(from, e.getKey(), e.getValue())
              .flatMap(moved -> now())
              .map(at -> append(paid, new Receipt(from, e.getKey(), e.getValue(), at)))));
}
```

**Today, with the plugin of javac** ([okay-tiny-direct](../direct.md)) — the prototype of the second draft:

```java
@Direct
static <R extends Bank & Time> Comp<List<Receipt>, R> payAll(String from, Map<String, Long> to) {
  List<Receipt> paid = new ArrayList<>();
  for (var e : to.entrySet()) {
    long left = $(balance(from));
    if (left >= e.getValue()) {
      $(move(from, e.getKey(), e.getValue()));
      long at = $(now());
      paid.add(new Receipt(from, e.getKey(), e.getValue(), at));
    }
  }
  return pure(paid);
}
```

**With the second draft:**

```java
static <R extends Bank & Time> Comp<List<Receipt>, R> payAll(String from, Map<String, Long> to) {
  List<Receipt> paid = new ArrayList<>();
  long total = 0;
  for (var e : to.entrySet()) {
    long left <- balance(from);
    if (left >= e.getValue()) {
      <- move(from, e.getKey(), e.getValue());
      long at <- now();
      paid.add(new Receipt(from, e.getKey(), e.getValue(), at));
      total += e.getValue();                       // a local changed after a binding: the plugin refuses it
    }
  }
  return Comp.pure(paid);
}
```

## What is left out, and why

- **The VM.** A program is a value and a handler a function: nothing is captured from the stack, so a rest of the
  program is resumed as often as a handler likes (`docs/machine.md`). The proposals change javac alone.
- **Higher kinds.** One type of program (`Comp`); nothing is abstracted over a type constructor.
- **Tail calls.** The machine is a trampoline; a program of any length runs in a constant stack.
- **`throws` for effects, or a `performs` clause.** Effects are not exceptions here, and a row is a type: the
  second draft is a syntax of monads, not an effect system.
- **An intersection as a type argument** — `Comp<Long, Bank & Time>` as the type of a field. A row today is a
  type variable of a method (`<R extends Bank & Time>`), and what keeps the handlers of an application is a class
  with such a parameter (`Boundary.Named`). That is a convenience, not a need, and would be a third proposal.

## What these drafts were checked against

Every "today" example is compiled by javac 21 and run; every "does not compile" is javac 26's own message, quoted.
The second draft's translation is the plugin's (`direct/`), with the two of its refusals that a compiler need not
make lifted, and the reasons given there.
