# JEP draft: Generic patterns — type refinement and type variables in patterns

```
Status    Draft (not submitted)
Type      Feature
Scope     SE
Component specification/language
Relates   JEP 440 (Record Patterns), JEP 441 (Pattern Matching for switch)
```

## Summary

Make a pattern tell javac what its match proves about types. (1) **Refinement:** in a branch whose pattern matched
a type of a generic sealed hierarchy, the type variables that the match determines are known there —
in `case IntLit i` of a `switch` over `Expr<T>`, `T` is `Integer`. (2) **Type variables in patterns:** a pattern may
name a type argument that the matched type has but the selector's type does not tell — `case <X> Bind<X, A> b` —
so that the parts of `b` that share it are known to share it.

## Goals

- An interpreter over a typed tree, a handler of typed operations, a decoder of a typed protocol written without an
  unchecked cast and without a helper method per branch.
- Nothing new at run time: the facts are static; erasure, the class files and the VM are as they are.
- No new power, only what can be said today in a longer and less safe way: every refinement is a cast that is
  always true, every type variable in a pattern a generic helper method.

## Non-goals

- Reified generics, or tests of type arguments at run time.
- Refinement of anything but type variables: a field's declared type, a wildcard's bound, a raw type.
- Higher-kinded types.

## Motivation

A generic sealed hierarchy indexed by a type is the usual way to give data its type — a GADT:

```java
sealed interface Expr<T> {}
record IntLit(int value) implements Expr<Integer> {}
record BoolLit(boolean value) implements Expr<Boolean> {}
record Add(Expr<Integer> left, Expr<Integer> right) implements Expr<Integer> {}
record If<T>(Expr<Boolean> cond, Expr<T> then, Expr<T> otherwise) implements Expr<T> {}
```

Java already understands half of it: a `switch` over an `Expr<Integer>` that leaves out `BoolLit` is exhaustive,
and one that names `BoolLit` is refused. It does not understand the other half. The evaluator:

```java
static <T> T eval(Expr<T> e) {
  return switch (e) {
    case IntLit i -> i.value();
    case BoolLit b -> b.value();
    case Add a -> eval(a.left()) + eval(a.right());
    case If<T> f -> eval(f.cond()) ? eval(f.then()) : eval(f.otherwise());
  };
}
```

is refused, in each of the first three branches:

```
error: incompatible types: bad type in switch expression
    int cannot be converted to T
```

though in the branch `case IntLit i` the value `e` is an `IntLit`, an `IntLit` is an `Expr<Integer>` and nothing
else, and so the `Expr<T>` that `e` is, is an `Expr<Integer>`: `T` is `Integer`. What is written instead is a
cast javac cannot check — `(T) (Integer) i.value()` — in every branch, under `@SuppressWarnings("unchecked")`.
A library of effects has the same shape at its centre: an operation says the type of its answer
(`record Balance(String account) implements Bank, Op<Long, Bank>`), and a handler must answer it with a value of
that type. Without refinement the handler is given a witness to answer through (`answer(op, value)` in this
library, `op.answer(value)` in okay-java), and the library has an unchecked cast inside.

The second half is the existential. A free monad's node for "a program, then a function of its value" hides the
type of that value:

```java
sealed interface Comp<A> {}
record Pure<A>(A value) implements Comp<A> {}
record Bind<X, A>(Comp<X> first, Function<X, Comp<A>> next) implements Comp<A> {}

static <A> A run(Comp<A> c) {
  return switch (c) {
    case Pure<A> p -> p.value();
    case Bind<?, A> b -> run(b.next().apply(run(b.first())));
  };
}
```

is refused — `inference variable A has incompatible bounds ... CAP#2` — because each use of `b` captures the `?`
anew: javac does not know that `first` and `next` share it. The way out is a generic method for that one branch,
`<X, A> A bind(Bind<X, A> b) { return run(b.next().apply(run(b.first()))); }`, called from the case. The machine
of this library (`Fx.java`) is full of them: a node taken apart in a method of its own, so that the types it hides
have names there.

## Description

### 1. Refinement

```java
static <T> T eval(Expr<T> e) {
  return switch (e) {
    case IntLit i -> i.value();                         // T is Integer here
    case BoolLit b -> b.value();                        // T is Boolean here
    case Add a -> eval(a.left()) + eval(a.right());     // T is Integer here
    case If<T> f -> eval(f.cond()) ? eval(f.then()) : eval(f.otherwise());
  };
}
```

A pattern whose type is a class of a generic hierarchy, tested against a value of a parameterized type of that
hierarchy, determines some of the type arguments; where they are type variables in scope, those variables are
known in the scope of the pattern's bindings.

### 2. Type variables in patterns

```java
static <A> A run(Comp<A> c) {
  return switch (c) {
    case Pure<A> p -> p.value();
    case <X> Bind<X, A> b -> run(b.next().apply(run(b.first())));     // first: Comp<X>; next: from X
  };
}
```

`<X>` before a pattern declares a type variable whose scope is the pattern's: the type of `b` is `Bind<X, A>`,
every part of `b` is of that one `X`, and `X` is what the matched value's type argument is — unknown, but one.

### Specification

**Grammar** (JLS 14.30.1). The two patterns that name a type may be preceded by type parameters:

```
TypePattern:    [TypeParameters] LocalVariableDeclaration
RecordPattern:  [TypeParameters] ReferenceType ( [ComponentPatternList] )
```

Only on a top-level pattern — not on a component of a record pattern — and the parameters have no bounds
(`<X extends N>` is an error): their bounds are the class's own (below). A type parameter declared so must
appear in the pattern's type.

**The equations of a match.** Let a pattern of type `P`, a class type, be tested against an expression of static
type `S`, where `S` is a parameterized type `G<A1, .., An>` of a generic class or interface `G`, and `P` is a
subtype of a parameterization `G<B1, .., Bn>` (JLS 4.10, using the inferred type arguments of a record pattern,
JLS 18.5.5). The match gives the equations `Ai = Bi`, for each `i` where `Ai` is not a wildcard.

Solve them as a unification in which the unknowns are (a) the type variables declared by the pattern (part 2) and
(b) the type variables that are in scope at the pattern — those of the enclosing methods, constructors and classes
— and that occur in an `Ai`. A solution assigns to some unknowns a type. Then:

- no solution: the pattern cannot match a value of type `S`. This is already a compile-time error for every case
  that matters (JLS 5.5: `S` cannot be cast to `P`); the rule adds no new error but one: a pattern whose equations
  bind a declared type parameter (part 2) to two different types.
- a solution: for each type variable `T` of (b) given a type `U`, the **refinement** `T ≡ U` holds in the scope in
  which the pattern's bindings are definitely matched (JLS 6.3.1): the case's guard and body, the true branch of an
  `instanceof`, the rest of a block after an `if (!(x instanceof P p)) return;`.

**What a refinement is.** Where `T ≡ U` holds, `T` and `U` are subtypes of each other (JLS 4.10): a value of `T` is
assignable to `U` and the other way, with no conversion and no warning. Refinements of the same variable that
hold at once must agree, or the code there cannot be reached and is an error. A refinement is a static fact: no
check is made for it at run time, and none is needed, as the next paragraph says.

**Why it is sound.** A class may not have two parameterizations of one generic interface among its supertypes (JLS
8.1.5). So a value whose class is a subtype of `P`, and hence of `G<B1..Bn>`, is a `G<..>` in one way only; if it is
also, by its static type, a `G<A1..An>`, then `Ai` and `Bi` are the same type for that value. A refinement is
false only where generics are already false: heap pollution (JLS 4.12.2), which an unchecked warning has told of.

**Type variables declared by a pattern** (part 2). Such a variable `X` is a fresh type variable, as a capture
variable is (JLS 5.1.10), for the argument of `P` it is written in; its bounds are those of the corresponding type
parameter of `P`'s class, the other arguments substituted. Its scope is that of the pattern's bindings. It may be
used in that scope as any type variable: in the types of locals, in explicit type arguments, in casts that are
checked (an unchecked cast warns as ever). It may not appear in the type of an expression whose value leaves that
scope — a `switch` expression's result, a `yield`, an assignment to a variable declared outside: such an
expression is a compile-time error ("type variable X escapes its pattern"), so that `X` needs no meaning outside.

**Exhaustiveness** (JLS 14.11.1.1) is unchanged: it already uses the parameterizations. A pattern with declared
type variables covers what the same pattern with `?` in their place covers.

**Erasure and code.** Nothing new: the erasure of `X` is the erasure of its bound; a refinement adds no instruction.
Where a value of a refined type variable is used as its refinement, the cast to the erasure that javac emits for
any generic use is emitted (as `(Integer)` where a `T ≡ Integer` is unboxed).

### Equivalences

Each part is a shorter way to say what Java says today:

| With this | Today |
|---|---|
| `case IntLit i -> i.value()` in `<T> T eval(Expr<T>)` | `case IntLit i -> (T) (Integer) i.value()`, unchecked |
| `case <X> Bind<X, A> b -> body` | `case Bind<?, A> b -> helper(b)`, and `<X> R helper(Bind<X, A> b) { return body; }` |

## Alternatives

- **`var X` in the type arguments** (`case Bind<var X, A> b`). Rejected: `var` means "inferred" everywhere else,
  and `X` is not inferred — it is abstract, one type no one knows. `<X>` before the pattern reads as the type
  parameters of a generic method read, which is what it is equivalent to.
- **Scala's convention, a lowercase name is a type variable** (`case b: Bind[x, A]`). Java has no such
  convention.
- **Refinement for the case body only, not the guard.** A guard is where a refined value is most often tested;
  leaving it out would make the rule irregular for no gain.
- **Status quo.** The casts are unchecked, so the compiler checks nothing a GADT is for; and the helper methods
  move each branch away from its pattern.

## Risks and assumptions

- **Source compatibility.** A refinement adds subtyping facts, and overload resolution uses subtyping: in a branch
  where `T ≡ Integer`, a call `m(t)` with `m(Object)` and `m(Integer)` both declared would pick `m(Integer)` where
  today it picks `m(Object)`. Such code — a pattern of a generic sealed type, and a value of the refined type
  variable passed to an overloaded method in its scope — is expected to be rare; a prototype is to measure it on a
  large body of code (the JDK, Maven Central) behind a flag that reports every resolution a refinement changes. If
  it is not rare, refinements are to be used for assignability only, not for applicability.
- **Inference.** The equations are solved before the body is attributed and do not take part in the inference of
  the body's invocations except as subtyping facts; javac's bound sets (JLS 18) are to treat a refined variable as
  equal to its refinement.

## Testing

The two examples above, and the machine of this library (`Fx.java`), written with both parts and compiled with no
unchecked warning; the TCK of pattern matching for refusals: a declared type parameter that escapes, two
refinements that disagree, a bound on a pattern's type parameter.
