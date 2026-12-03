package okay.tiny.sugar.processor;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

/**
 * The sugar: it only generates. An effect marked {@code @Effect} — a sealed interface, a record for each
 * operation — is given {@code NameOps} beside it: a function for each operation, its port as a plain interface,
 * the handler that answers by a port, and put (any handler of it among those of a Has). An effect said of a
 * template — an interface with no method — is given put alone. What is generated is ordinary source over
 * {@code okay.tiny.Fx} and {@code okay.tiny.Has}; nothing of this module is needed at run time.
 */
@SupportedAnnotationTypes(SugarProcessor.EFFECT)
public final class SugarProcessor extends AbstractProcessor {
  static final String EFFECT = "okay.tiny.sugar.Effect";
  static final String OP = "okay.tiny.Fx.Op";

  /** Made by javac, which finds it by META-INF/services when the module is on the processor path. */
  public SugarProcessor() {}

  /** An operation: its function's name, its record, the record's type parameters, the type of its answer. */
  record Operation(String name, String record, List<String> typeParams, String answer, List<Param> params) {
    String declared() { return params.stream().map(p -> p.type + " " + p.name).collect(Collectors.joining(", ")); }
    String passed() { return params.stream().map(Param::name).collect(Collectors.joining(", ")); }
    /** the type a method that answers it returns: a primitive for its box, void for Void */
    String returned() { return UNBOXED.getOrDefault(answer, answer); }
    String generics(String more) {
      List<String> all = new ArrayList<>(typeParams);
      if (more != null) all.add(more);
      return all.isEmpty() ? "" : "<" + String.join(", ", all) + "> ";
    }
  }

  record Param(String type, String name) {}

  static final Map<String, String> UNBOXED = Map.of("java.lang.Void", "void", "java.lang.Long", "long",
      "java.lang.Integer", "int", "java.lang.Boolean", "boolean", "java.lang.Double", "double",
      "java.lang.Short", "short", "java.lang.Byte", "byte", "java.lang.Character", "char", "java.lang.Float", "float");

  /** What is refused, at the element it is refused for. */
  static final class Refused extends RuntimeException {
    private static final long serialVersionUID = 1;
    final transient Element at;
    Refused(Element at, String message) {
      super(message);
      this.at = at;
    }
  }

  @Override
  public SourceVersion getSupportedSourceVersion() { return SourceVersion.latestSupported(); }

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
    for (TypeElement annotation : annotations) {
      for (Element e : round.getElementsAnnotatedWith(annotation)) {
        try {
          effect((TypeElement) e);
        } catch (Refused r) {
          processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, r.getMessage(), r.at);
        }
      }
    }
    return true;
  }

  private void effect(TypeElement type) {
    // an effect said of a template of Std — interface Count { State<Integer, Count> state = State.of(..); } — has
    // no records of its own: it is given the function that puts its handlers alone
    boolean template = type.getKind() == ElementKind.INTERFACE && !type.getModifiers().contains(Modifier.SEALED)
        && type.getTypeParameters().isEmpty() && type.getEnclosedElements().stream()
            .noneMatch(e -> e.getKind() == ElementKind.METHOD && e.getModifiers().contains(Modifier.ABSTRACT));
    List<Operation> operations = template ? List.of() : operations(type);
    String name = type.getSimpleName() + "Ops";
    String effect = type.getSimpleName().toString();
    boolean imported = !effect.equals("Fx") && !effect.equals(name) && !effect.equals("Port");
    if (!imported) effect = type.getQualifiedName().toString();
    String access = type.getModifiers().contains(Modifier.PUBLIC) ? "public " : "";
    Set<String> taken = new HashSet<>();
    for (Operation o : operations) for (String p : o.typeParams) taken.add(p.split(" ")[0]);
    String row = taken.contains("R") ? "Row" : "R";
    String part = taken.contains("B") ? "Part" : "B";
    StringBuilder s = new StringBuilder();
    s.append("package ").append(packageOf(type)).append(";\n\n");
    s.append("import okay.tiny.Fx;\n");
    s.append("import okay.tiny.Has;\n");
    if (imported) s.append("import ").append(type.getQualifiedName()).append(";\n");
    s.append("\n");
    if (template) {
      s.append("/**\n * The function that puts a handler of {@link ").append(type.getQualifiedName());
      s.append("} among those of a\n * {@link Has}. Generated by okay-tiny-sugar.\n */\n");
    } else {
      s.append("/**\n * The operations of {@link ").append(type.getQualifiedName());
      s.append("} as functions, its port as a\n");
      s.append(" * plain interface, the handler that answers by a port, and the function that puts a handler of it\n");
      s.append(" * among those of a {@link Has}. Generated by okay-tiny-sugar.\n */\n");
    }
    // No @Generated: no processor claims it, and a build with -Xlint:all -Werror would fail on that
    s.append(access).append("final class ").append(name).append(" {\n  private ").append(name).append("() {}\n");
    for (Operation o : operations) {
      s.append("\n  /** {@code perform(new ").append(o.record).append("(..))} */\n");
      String record = o.record;
      s.append("  ").append(access).append("static ").append(o.generics(row + " extends " + effect));
      s.append("Fx.Comp<").append(o.answer).append(", ").append(row).append("> ").append(o.name).append("(");
      s.append(o.declared()).append(") {\n    return Fx.perform(new ").append(record);
      s.append(o.typeParams.isEmpty() ? "" : "<>").append("(").append(o.passed()).append("));\n  }\n");
    }
    if (template) {
      put(s, access, effect, Set.of());
      s.append("}\n");
      String source = s.toString();
      if (imported) source = source.replace(type.getQualifiedName() + ".", effect + ".");
      write(packageOf(type) + "." + name, source, type);
      return;
    }
    s.append("\n  /** The port: a method for each operation, its value the answer. */\n");
    s.append("  ").append(access).append("interface Port {\n");
    for (Operation o : operations) {
      s.append("    ").append(o.generics(null)).append(o.returned()).append(" ").append(o.name).append("(");
      s.append(o.declared()).append(");\n");
    }
    s.append("  }\n\n");
    s.append("  /** The handler that only answers: each operation by the port's method, where it is asked. */\n");
    s.append("  ").append(access).append("static <").append(part).append(", ").append(row).append("> Fx.Handler<");
    s.append(effect).append(", ").append(part).append(", ").append(part).append(", ").append(row);
    s.append("> answeredBy(Port port) {\n    java.util.Objects.requireNonNull(port, \"a port\");\n");
    s.append("    return Fx.handling(").append(effect).append(".class, op -> switch (op) {\n");
    for (Operation o : operations) {
      String call = "port." + o.name + "(" + o.params.stream().map(p -> "o." + p.name + "()")
          .collect(Collectors.joining(", ")) + ")";
      s.append("      case ").append(o.record).append(o.typeParams.isEmpty() ? "" : "<?>").append(" o -> ");
      if (o.returned().equals("void")) {
        s.append("{\n        ").append(call).append(";\n        yield Fx.answer(o, null);\n      }\n");
      } else {
        s.append("Fx.answer(o, ").append(call).append(");\n");
      }
    }
    s.append("    });\n  }\n");
    Set<String> named = new HashSet<>();
    for (Operation o : operations) named.add(o.name);
    put(s, access, effect, named);
    s.append("}\n");
    String source = s.toString();
    if (imported) source = source.replace(type.getQualifiedName() + ".", effect + ".");
    write(packageOf(type) + "." + name, source.replaceAll("\\bjava\\.lang\\.(?=[A-Z]\\w*\\b(?!\\.))", ""), type);
  }

  /**
   * The function that puts any handler of the effect among those of a Has: its signature says the effect, so javac
   * knows it is answered ({@code okay.tiny.Has}); the handler's clauses ask what is around it, M. Named put, or
   * putHandler where an operation is named put.
   */
  private static void put(StringBuilder s, String access, String effect, Set<String> named) {
    String put = named.contains("put") ? "putHandler" : "put";
    s.append("\n  /** Puts a handler of ").append(effect);
    s.append(" inside those of {@code in}: then javac knows it is ");
    s.append("answered. */\n");
    s.append("  @SuppressWarnings(\"unchecked\")\n");
    s.append("  ").append(access).append("static <R, P, M extends P, X, A, B> Has<R, M, ? extends ").append(effect);
    s.append(", X, B> ").append(put).append("(\n      Has<R, P, M, A, B> in, Fx.Handler<").append(effect);
    s.append(", X, A, ? super M> handler) {\n");
    s.append("    return (Has<R, M, ? extends ").append(effect).append(", X, B>) Has.put(in, handler);\n  }\n");
  }

  /** The operations of an effect: the records among its subtypes, each an {@code Op<A, F>} of that effect. */
  private List<Operation> operations(TypeElement effect) {
    if (effect.getKind() != ElementKind.INTERFACE || !effect.getModifiers().contains(Modifier.SEALED)) {
      throw new Refused(effect, "@Effect is for an effect: a sealed interface whose operations are records, each an "
          + "Op<Answer, Effect>");
    }
    if (!effect.getTypeParameters().isEmpty()) {
      throw new Refused(effect, "@Effect: an effect with type parameters is not supported; a template of effects is "
          + "said as Std's are, and asked with its own words");
    }
    List<TypeElement> found = new ArrayList<>();
    for (Element e : effect.getEnclosedElements()) if (e.getKind() == ElementKind.RECORD) found.add((TypeElement) e);
    for (TypeMirror permitted : effect.getPermittedSubclasses()) {
      TypeElement p = (TypeElement) processingEnv.getTypeUtils().asElement(permitted);
      if (p.getKind() == ElementKind.RECORD && !found.contains(p)) found.add(p);
    }
    List<Operation> out = new ArrayList<>();
    Set<String> names = new HashSet<>();
    for (TypeElement record : found) {
      DeclaredType op = opOf(record.asType());
      if (op == null) continue;
      TypeMirror of = op.getTypeArguments().get(1);
      if (!processingEnv.getTypeUtils().isSameType(of, effect.asType())) {
        throw new Refused(record, "@Effect: " + record.getSimpleName() + " says it is an operation of " + of
            + ", not of " + effect.getSimpleName());
      }
      List<String> typeParams = record.getTypeParameters().stream().map(this::declared).toList();
      List<Param> params = new ArrayList<>();
      for (RecordComponentElement c : record.getRecordComponents()) {
        params.add(new Param(c.asType().toString(), c.getSimpleName().toString()));
      }
      String simple = record.getSimpleName().toString();
      String name = Character.toLowerCase(simple.charAt(0)) + simple.substring(1);
      if (SourceVersion.isKeyword(name)) name = name + "_";
      if (!names.add(name)) throw new Refused(record, "@Effect: two operations named " + name);
      out.add(new Operation(name, record.getQualifiedName().toString(), typeParams,
          op.getTypeArguments().get(0).toString(), params));
    }
    if (out.isEmpty()) {
      throw new Refused(effect, "@Effect: " + effect.getSimpleName() + " has no operations: no record that is an "
          + "Op<Answer, " + effect.getSimpleName() + ">");
    }
    return out;
  }

  /** The {@code Op<A, F>} among an operation's supertypes. */
  private DeclaredType opOf(TypeMirror operation) {
    ArrayDeque<TypeMirror> queue = new ArrayDeque<>(List.of(operation));
    Set<String> visited = new HashSet<>();
    while (!queue.isEmpty()) {
      TypeMirror t = queue.poll();
      if (!visited.add(t.toString())) continue;
      if (t instanceof DeclaredType d && ((TypeElement) d.asElement()).getQualifiedName().contentEquals(OP)
          && d.getTypeArguments().size() == 2) {
        return d;
      }
      queue.addAll(processingEnv.getTypeUtils().directSupertypes(t));
    }
    return null;
  }

  private String declared(TypeParameterElement p) {
    String bounds = p.getBounds().stream().map(TypeMirror::toString).filter(b -> !b.equals("java.lang.Object"))
        .collect(Collectors.joining(" & "));
    return p.getSimpleName() + (bounds.isEmpty() ? "" : " extends " + bounds);
  }

  private String packageOf(TypeElement type) {
    return processingEnv.getElementUtils().getPackageOf(type).getQualifiedName().toString();
  }

  private void write(String name, CharSequence source, TypeElement from) {
    try (Writer w = processingEnv.getFiler().createSourceFile(name, from).openWriter()) {
      w.append(source);
    } catch (IOException e) {
      throw new Refused(from, "okay-tiny-sugar could not write " + name + ": " + e.getMessage());
    }
  }
}
