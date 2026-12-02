# JEP draft: Monadic statements

```
Status    Draft (not submitted)
Type      Feature
Scope     SE
Component specification/language
Prototype okay-tiny-direct (direct/), a plugin of javac: the same translation from an expression `$(p)`
```

## Summary

A statement that binds the value of a program — `long left <- balance(from);` — in the body of a method or a
lambda whose result is a program. The compiler makes the rest of the body the function that follows: a call of the
type's own static `bind`. `if`, `switch`, the loops, `break` and `continue`, and locals that change, are written as
in any Java method; the type decides what binding means, by two static methods it declares.

## Goals

- Programs over a free monad — algebraic effects, as this library has them — written as plain Java: answers in
  locals, a loop where a loop is meant.
- For any type that declares `bind` and `pure`: `Optional`, a future, a parser, a generator — not one library's.
- Exactly the meaning of the chain of `bind` one would write by hand, so that a type's laws are the statements'
  laws, and a rest of the program resumed twice runs twice — each time with its own locals.
- A translation in the compiler alone: no class file change, no VM change, no library in the JDK it depends on.

## Non-goals

- An effect system: what a program may do is its type, as it is today (`Comp<A, R>`, `R extends Bank & Time`).
- Higher-kinded types, type classes, a `Monad` interface in the JDK.
- Bindings inside `try`, in this first version.
- A binding inside an expression (`f(<- p)`, `p.bind`): a binding is a statement.

## Motivation

A program of effects is a value, and the language to make one is `flatMap`. A loop of them is a fold, a branch a
conditional expression, a local that changes a value carried through both:

```java
static <R extends Bank & Time> Comp<List<Receipt>, R> payAll(String from, Map<String, Long> to) {
  return fold(List.copyOf(to.entrySet()), List.<Receipt>of(), (paid, e) ->
      balance(from).flatMap(left -> left < e.getValue() ? pure(paid)
          : move(from, e.getKey(), e.getValue())
              .flatMap(moved -> now())
              .map(at -> append(paid, new Receipt(from, e.getKey(), e.getValue(), at)))));
}
```

This compiles, and javac infers every type in it; what it lacks is the shape of the code it means — a loop over
the payees, an `if`, a list that grows. With this proposal:

```java
static <R extends Bank & Time> Comp<List<Receipt>, R> payAll(String from, Map<String, Long> to) {
  List<Receipt> paid = new ArrayList<>();
  for (var e : to.entrySet()) {
    long left <- balance(from);
    if (left >= e.getValue()) {
      <- move(from, e.getKey(), e.getValue());
      long at <- now();
      paid.add(new Receipt(from, e.getKey(), e.getValue(), at));
    }
  }
  return Comp.pure(paid);
}
```

The same notation is Haskell's `do`, Scala's `for` and F#'s computation expressions; C#'s `await` and
Kotlin's `suspend` are the same translation for one type, built in. This library has the translation as a plugin of
javac (`@Direct`, `$(program)`), which shows that it needs nothing but the compiler — and, by what it must refuse,
where the compiler can do better than a plugin.

## Description

### Statements

```java
T x <- e;       // binds the value of the program e to a new local x of type T (T may be var)
<- e;           // binds it to nothing: e is run for what it does
```

A binding statement may appear only in a **monadic body** (below), and only where a statement may: in its block,
in a block nested in it, in the branches of an `if`, in the body of a loop, in a rule of a `switch` statement. Not
in a `try`, a `catch`, a `finally`, a `synchronized`, a `switch` expression, or a `switch` with `case ..:` labels.

`<-` is the two tokens `<` and `-` with nothing between them. No program that compiles today changes meaning: in
the positions where a binding statement may begin — after the type and name of a declaration with no `=`, or at the
start of a statement — `<` cannot appear today.

### The protocol

A body's result type is the return type of its method, or the return type of its lambda's function type. Let `C`
be the class or interface of that type's erasure. The body is **monadic** if it contains a binding statement
(not counting those in lambdas and classes nested in it), and then `C` must declare two accessible static methods:

```java
static .. bind(m, f)     // a program, and a function of its value to the program that follows
static .. pure(a)        // a program of a value, which asks nothing
```

They are found by name in `C` and resolved, at each use, by the ordinary rules of method invocation (JLS 15.12)
— no type of the JDK names them, and no other signature is required. This library declares them (`Fx.Comp`), and its plugin of direct style writes
every `$` with `Comp.bind`:

```java
public sealed interface Comp<A, R> {
  static <X, A, R> Comp<A, R> bind(Comp<X, ? super R> first,
                                   Function<? super X, ? extends Comp<A, ? super R>> next) { .. }   // first.flatMap(next)
  static <A, R> Comp<A, R> pure(A value) { return new Pure<>(value); }
}
```

What the plugin learnt of it: with nothing to tell it the row, javac infers the row of a `bind` from the binds
around it, and for binds one inside another that search grows fast with the depth — the plugin's own test
programs, written with `Comp.bind` alone, did not compile in ten minutes. The plugin, before attribution, gives
each `bind` the method's row as an argument (`Do.bindIn(row, ..)`, which calls `Comp.bind`), and they compile at
once. A compiler that translates after attribution knows the types of what it binds and writes them: it has no
such search to make.

For a lambda, `C` is known when the lambda's target is: `fold(items, 0L, (sum, item) -> { long p <- price(item);
return Comp.pure(sum + p); })` is a monadic lambda body, `C` being `Comp` by `fold`'s parameter, whatever the type
arguments inferred.

### The translation

The meaning is given by a translation of the body into Java without binding statements, typed after it as any Java
is. It is the specification, not a required implementation: a compiler may make other code with the same meaning.

Notation: `⟦S⟧` is the translation of a sequence of statements `S` that ends a monadic body — its completion is a
`return` of a program. `L` is the set of locals in scope that are used after a point.

1. **No binding.** A sequence with no binding statement at any depth is its own translation.
2. **A statement before.** `⟦ s; S ⟧` = `s; ⟦S⟧`, where `s` has no binding statement.
3. **A binding.**
   `⟦ T x <- e; S ⟧` = `return C.bind(e, (T x) -> { ⟦S⟧ });`, and `⟦ <- e; S ⟧` the same with a parameter no code
   can name. `e` is evaluated where the statement is; the rest, each time the function is applied.
4. **`if`**, with a binding in a branch, and `S` after it:
   `⟦ if (c) A else B; S ⟧` = `if (c) { ⟦ A; j(L) ⟧ } else { ⟦ B; j(L) ⟧ }`, where `j` is a function of the
   locals `L` whose body is `⟦S⟧`, and `j(L)` its call, in a `return`. A branch that ends with a `return` of its
   own does not call `j`. A `switch` statement of rules is the same, a branch for each rule.
5. **`while`**, with a binding in its body:
   `⟦ while (c) B; S ⟧` = `return loop(L);`, where `loop` is a function of `L` whose body is
   `if (c) { ⟦ B; back(L) ⟧ } else { ⟦S⟧ }`, and `back(L)` is `return C.bind(C.pure(null), ignored -> loop(L));`.
   `continue` is `back(L)`, `break` is `⟦S⟧` (both in a `return`, as the call of a function `after(L)` whose body
   is `⟦S⟧`); labelled ones go to their loop's.
6. **`do`, `for`, the for-each** are the `while` of JLS 14.13 and 14.14: a basic `for`'s update is run before
   `back`; a for-each over an array goes by an index, over an `Iterable` by its `Iterator`.
7. **`return e;`** is as written: `e` is a program, of the body's result type. (`return Comp.pure(v)` for a value.)

**Locals that change.** Every function the translation makes — the `bind`'s function, `j`, `loop`, `after` —
begins with its own locals: for each local of `L`, a new variable of the same name and type, initialised from the
value the old one had when the function was made (at a binding) or called (at `j`, `loop`, `after`). So a local
may be assigned after a binding, as in any method; and when a handler applies the same function twice — a rest of
the program resumed twice — each run has its own locals, as it would if the method were called twice. Objects are
not copied: the list `paid` above is one list, whose additions both runs see. That is the meaning of a reference,
not a choice of this proposal, and a handler that resumes more than once is to be read with it in mind. One such
object the translation itself makes: the `Iterator` of a for-each over an `Iterable` (rule 6). Two runs of a rest
resumed in the middle of such a loop would advance one iterator. An open question of this draft: whether a
for-each with a binding takes its elements once, as a list, when the loop begins (`List.copyOf`, then an index —
each run its own position, at the cost of a copy), or keeps the iterator and says so; over an array, or a `List`
by an index written by hand, the question does not arise.

**The values of locals in lambdas.** A lambda or a local class in a monadic body may use a local of the body only if
it is effectively final in the whole body, as written (JLS 4.12.4) — as today; the copies the translation makes do
not make a changing local effectively final.

**Definite assignment** (JLS 16) is computed on the body as written; the translation keeps it.

**Exceptions.** The functions of the translation are lambdas of `bind`'s parameter type: a checked exception may be
thrown after a binding only if that type's function allows it — for `java.util.function.Function`, not at all. An
unchecked exception thrown in the rest of a program is thrown where the rest is run: by whoever applies the
function — the type's own code, for a free monad its interpreter.

**Stack.** A loop runs one `bind` a turn, including the turns in which no binding is reached (rule 5's `back`). For a
type whose `bind` makes a value — a free monad — a loop of any length takes no stack; for one whose `bind` runs the
function at once — `Optional` — a loop of `n` turns takes `n` frames. The type decides; the compiler adds no
trampoline of its own.

### Compile-time errors

- a binding statement in a body that is not monadic, or whose class declares no applicable `bind` or `pure`;
- a binding statement in a `try`, `catch`, `finally`, `synchronized`, `switch` expression or `switch` of
  `case ..:` labels; in a constructor, an initializer, a field's initializer;
- the errors of the translated code, which javac is to report at the statement as written, in its words — "`e` is
  not a program of `Comp`", not "no suitable method found for bind".

### Debugging

Each statement keeps its line. A stack trace shows the functions of the translation as the lambdas they are
(`lambda$payAll$2`); a debugger steps through the body in the order it is written, from one function to the next.

## What the prototype shows

The plugin (`docs/direct.md`) is this translation, from an expression `$(program)` instead of a statement: rules
1 to 7 — every loop with `break` and `continue`, a `switch` statement of rules or of cases, the join after an `if`,
and locals that change, each function with its own — compiled and run by its tests, among them a handler that
resumes a rest twice from inside a loop, and a loop of a million turns in 256k of stack. `j`, `loop` and `after`
are the methods of a class it makes in the body, of the locals as parameters; a for-each that leaves the loop or
changes a local takes its elements once, as a list, and goes by an index — the plugin's answer to the open question
of rule 6. Its types are javac's: it has the files attributed once as written — where `$` is an ordinary
method — and writes the translation with the type of every local, value and lambda said, so the attribution of what
it wrote infers nothing; a compiler that translates after attribution has them at hand, and needs no second
pass. What it still refuses, it refuses because it rewrites a tree, not the language — and a compiler need not:

| The plugin refuses | Because | Here |
|---|---|---|
| a case that falls into the next | each case is a branch | a fall is the call of the next case's function |
| a `$` after a call in the same statement (`f(g(), $(p))`) | `p` would be run before `g()` | a binding is a statement: nothing in its statement is before it |

One thing the plugin has that this draft leaves for later: `try { .. $ .. } finally { .. }`, as the library's
`ensuring`. A `try` would need a third method of the protocol, and its meaning when a rest is resumed twice — the
`finally` runs once a run — said with it.

## Alternatives

- **A binding expression** (`bind e`, `e.bind`, the plugin's `$(e)`). More compact, and the same translation after
  A-normal form; but the order of evaluation then is a rule to learn, and the binding of `p` in `f(g(), bind p)`
  must say whether `g()` runs once or once a resumption. A statement has no such question.
- **Effects in the signature** (`List<Receipt> payAll(..) performs Bank, Time`, the call itself a binding, as
  Kotlin's `suspend`). Specific to effects, and the point where a program may wait — and, with a handler that
  resumes twice, run again — is not marked in the code.
- **A state machine,** as C#'s `async`: the locals in the fields of one object, which is the rest. A rest resumed
  twice would need that object copied; the functions of this translation are values, and resumed as often as one
  likes.
- **A `Monad` interface in the JDK.** Without higher kinds it cannot say `bind`'s type; the static methods found by
  name, as `for` finds `iterator`, need none.

## Risks and assumptions

- **Readers** must learn that the code after a binding may run once, twice or never — which is what a handler of
  effects is for. The `<-` is the mark of where.
- **Cost.** A function and a call of `bind` for each binding, and one for each turn of a loop that binds: what the
  chain written by hand costs. This library's machine runs such a turn in about 10 ns.
- **The protocol by name** may find a `bind` that is not one. It is looked for only in a body that has a binding
  statement, so no program that compiles today is affected.

## Testing

Every example of `docs/direct.md` and `direct/src/test` written with binding statements, compiled, run, and the
results compared with the plugin's; the programs of this library's `WaysTest`, each written as a chain and as
statements, under handlers that resume once, twice and never, giving the same results; the refusals above.

## Dependencies

None. With [generic patterns](generic-patterns.md), the handlers and the machine are written without an unchecked
cast; without it, they are written as today.
