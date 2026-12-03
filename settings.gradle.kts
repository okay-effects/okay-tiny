rootProject.name = "okay-tiny"

// a service of beans, transactions and a controller written with okay-tiny: tests, not a part of the library
include("spring-sample")

// direct style: a compiler plugin that rewrites methods marked @Direct into chains of flatMap; apart from the library
include("direct")

// what a Spring Boot service needs beside the library: a transaction around a part of a program, the operations of
// a use case in a log and in the metrics. An artifact of its own; Spring is the application's, not a dependency
include("spring")

// optional sugar: an annotation processor that generates, for an effect marked @Effect, a function for each
// operation and its port as a plain interface (docs/sugar.md). The library knows nothing of it
include("sugar")

// plugins { id("io.github.okay-effects.direct") }: a Java build compiles @Direct methods with the plugin of direct/
include("gradle-plugin")

// the check at compile time: an annotation processor that refuses a handler put with its type arguments written
include("check")
