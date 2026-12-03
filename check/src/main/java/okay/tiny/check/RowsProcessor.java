package okay.tiny.check;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

/**
 * Refuses a handler put with its type arguments written — {@code Fx.<B>top().<R, A>handler(h)} — in every file
 * javac compiles with it. ({@code Has} needs no such check: what it answers is a capture no type argument can say.)
 *
 * <p>A row is a type variable bounded by effects, and the set inside the handlers is a type variable bounded by what
 * they answer: javac infers it as exactly that, their meet. Written by hand it may be any type below it — one that
 * also says an effect no handler answers — and the program compiles, and fails when that effect is asked. Java can
 * say "exactly these" in no signature (DESIGN.md section 4), so it is checked here: after javac has attributed a
 * class, each call with type arguments written is resolved to the method it calls.
 *
 * <p>Only the public API of javac (com.sun.source): no {@code --add-exports}. It claims no annotation, so other
 * processors see them all. Where annotations are processed at all, javac's {@code -Xlint:processing} warns of those
 * no processor claimed (JUnit's, say) — whatever the processors are said to be of: under {@code -Werror}, add
 * {@code -Xlint:-processing}. javac starts no processor after one that claims every annotation ("*", true). A javac
 * that is not javac (no JavacTask) is left alone.
 */
@SupportedAnnotationTypes("*")
public final class RowsProcessor extends AbstractProcessor {
  /** The methods whose type arguments say the set inside the handlers: by the class they are of. */
  static final Set<String> PUT = Set.of("okay.tiny.Fx.Handlers");

  static final String SAID = "okay-tiny: a handler is put with its type arguments written: the set of effects inside"
      + " the handlers would be what is written, not what they answer, and an effect no handler answers would"
      + " compile and fail when asked. Let javac infer them: handler(h)";

  @Override public SourceVersion getSupportedSourceVersion() { return SourceVersion.latestSupported(); }

  @Override public synchronized void init(ProcessingEnvironment env) {
    super.init(env);
    JavacTask task;
    try {
      task = JavacTask.instance(env);
    } catch (IllegalArgumentException | UnsupportedOperationException notJavac) {
      return;
    }
    Trees trees = Trees.instance(env);
    Types types = env.getTypeUtils();
    Set<Tree> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    task.addTaskListener(new TaskListener() {
      @Override public void finished(TaskEvent event) {
        if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getTypeElement() == null) return;
        TreePath type = trees.getPath(event.getTypeElement());
        if (type == null || !seen.add(type.getLeaf())) return;
        check(trees, types, type, event.getCompilationUnit(), seen);
      }
    });
  }

  private static void check(Trees trees, Types types, TreePath type, CompilationUnitTree unit, Set<Tree> seen) {
    new TreePathScanner<Void, Void>() {
      @Override public Void visitClass(ClassTree inner, Void none) {
        seen.add(inner);                            // a class inside: checked with this one, not again
        return super.visitClass(inner, none);
      }

      @Override public Void visitMethodInvocation(MethodInvocationTree call, Void none) {
        if (!call.getTypeArguments().isEmpty()) {
          Element method = trees.getElement(getCurrentPath());
          if (method != null && method.getKind() == ElementKind.METHOD
              && method.getSimpleName().contentEquals("handler")
              && method.getEnclosingElement() instanceof TypeElement of
              && PUT.contains(of.getQualifiedName().toString())) {
            trees.printMessage(Diagnostic.Kind.ERROR, SAID, call.getMethodSelect(), unit);
          }
        }
        if (call.getArguments().size() == 1) handled(call);
        has(call);
        return super.visitMethodInvocation(call, none);
      }

      /**
       * Has, said plainly where javac refuses it: a step whose handler's clauses ask what no handler put around it
       * answers; Has.as of a class that names an effect no handler put answers, or of handlers one of which changes
       * the type of the part; a run, of a Has or of what one keeps, of a program that asks more.
       */
      private void has(MethodInvocationTree call) {
        List<? extends ExpressionTree> args = call.getArguments();
        String name = call.getMethodSelect() instanceof MemberSelectTree select ? select.getIdentifier().toString()
            : call.getMethodSelect() instanceof IdentifierTree named ? named.getName().toString() : "";
        if (args.size() == 2 && named(type(args.get(0)), "okay.tiny.Has") instanceof DeclaredType in) {
          List<TypeMirror> answered = effects(in.getTypeArguments().get(1));
          if (name.equals("as") && args.get(1) instanceof MemberReferenceTree made
              && trees.getElement(new TreePath(getCurrentPath(), made.getQualifierExpression())) instanceof TypeElement
                  kept && !kept.getTypeParameters().isEmpty()) {
            List<TypeMirror> missing = missing(answered, effects(kept.getTypeParameters().get(0).asType()));
            if (!missing.isEmpty()) {
              said(args.get(1), kept.getSimpleName() + " names " + names(missing) + ", which no handler put answers: "
                  + "put " + (missing.size() == 1 ? "its handler" : "theirs"));
            }
            TypeMirror inside = in.getTypeArguments().get(2), whole = in.getTypeArguments().get(3);
            if (!types.isSameType(inside, whole)) {
              said(args.get(1), "a handler put changes the type of the part (" + shortly(inside) + " to "
                  + shortly(whole) + "): what is kept is run for programs of every type, so its handlers keep it");
            }
            return;
          }
          if (args.get(1) instanceof MethodInvocationTree made
              && trees.getElement(new TreePath(getCurrentPath(), made)) instanceof ExecutableElement maker
              && maker.getReturnType() instanceof DeclaredType handler && handler.getTypeArguments().size() == 4
              && handler.getTypeArguments().get(3) instanceof TypeVariable row
              && maker.getTypeParameters().stream().anyMatch(p -> p.asType().equals(row))) {
            List<TypeMirror> missing = missing(answered, effects(row));
            if (!missing.isEmpty()) {
              said(args.get(1), made + " asks " + names(missing) + ", which no handler put around it answers: put "
                  + (missing.size() == 1 ? "its handler" : "theirs") + " before it");
            }
          }
          return;
        }
        if (args.size() >= 1 && name.equals("run") && call.getMethodSelect() instanceof MemberSelectTree select) {
          TypeMirror on = type(select.getExpression());
          List<TypeMirror> answered;
          if (named(on, "okay.tiny.Has") instanceof DeclaredType has) {
            answered = effects(has.getTypeArguments().get(1));
          } else if (named(on, "okay.tiny.Has.Named") instanceof DeclaredType kept) {
            answered = effects(kept.getTypeArguments().get(0));
          } else {
            return;
          }
          List<TypeMirror> missing = missing(answered, asked(args.get(0)));
          if (!missing.isEmpty()) {
            said(args.get(0), args.get(0) + " asks " + names(missing) + ", which no handler put answers: put "
                + (missing.size() == 1 ? "its handler" : "theirs"));
          }
        }
      }

      /** The type, or its supertype, that is of this class: null where none is. */
      private DeclaredType named(TypeMirror type, String name) {
        if (!(type instanceof DeclaredType declared)) return null;
        if (((TypeElement) declared.asElement()).getQualifiedName().contentEquals(name)) return declared;
        for (TypeMirror above : types.directSupertypes(type)) {
          DeclaredType found = named(above, name);
          if (found != null) return found;
        }
        return null;
      }

      /** A type without the names of its packages. */
      private String shortly(TypeMirror type) { return type.toString().replaceAll("\\b[a-z][\\w]*\\.", ""); }

      private List<TypeMirror> missing(List<TypeMirror> answered, List<TypeMirror> asked) {
        List<TypeMirror> out = new ArrayList<>();
        for (TypeMirror one : asked) if (!answers(answered, one)) out.add(one);
        return out;
      }

      private String names(List<TypeMirror> effects) {
        StringBuilder out = new StringBuilder();
        for (TypeMirror one : effects) {
          out.append(out.length() == 0 ? "" : ", ").append(types.asElement(one).getSimpleName());
        }
        return out.toString();
      }

      /**
       * Fx.<B>top().handler(h1)..handle(part), and Fx.run(part): what the part asks that no handler of the chain
       * answers, said plainly — javac's own words are of inference variables. What it asks: the bounds of the row
       * of the method that made it, as declared; what is answered: the effects of the handlers written in the chain,
       * and the row a row() says stays. Where the chain is not written there (held in a variable), nothing is said.
       */
      private void handled(MethodInvocationTree call) {
        // The call is javac's error where the part asks more: then it is of no method, and is known by its name —
        // a handle of a chain of handlers written down to top() or row(), or a run of a program
        Element method = trees.getElement(getCurrentPath());
        String name = call.getMethodSelect() instanceof MemberSelectTree select ? select.getIdentifier().toString()
            : call.getMethodSelect() instanceof IdentifierTree named ? named.getName().toString() : "";
        String owner = method instanceof ExecutableElement called
            && called.getEnclosingElement() instanceof TypeElement of ? of.getQualifiedName().toString() : null;
        ExpressionTree part = call.getArguments().get(0);
        List<TypeMirror> answered = new ArrayList<>();
        if (name.equals("handle") && (owner == null || owner.equals("okay.tiny.Fx.Handlers"))) {
          if (!(call.getMethodSelect() instanceof MemberSelectTree select)
              || !chain(select.getExpression(), answered)) {
            return;
          }
        } else if (!(name.equals("run")
            && (owner == null ? program(part) && ofFx(call) : owner.equals("okay.tiny.Fx")))) {
          return;
        }
        List<TypeMirror> missing = new ArrayList<>();
        for (TypeMirror asked : asked(part)) if (!answers(answered, asked)) missing.add(asked);
        if (missing.isEmpty()) return;
        StringBuilder names = new StringBuilder();
        for (TypeMirror one : missing) {
          names.append(names.length() == 0 ? "" : ", ").append(types.asElement(one).getSimpleName());
        }
        said(part, part + " asks " + names + ", which no handler " + (answered.isEmpty() ? "" : "around it ")
            + "answers: put " + (missing.size() == 1 ? "its handler" : "theirs"));
      }

      /** Fx's run: run(..) imported, or Fx.run(..) — not a run of a Has, whose words are has(..)'s. */
      private boolean ofFx(MethodInvocationTree call) {
        return call.getMethodSelect() instanceof IdentifierTree
            || call.getMethodSelect() instanceof MemberSelectTree select
                && select.getExpression().toString().replaceAll(".*\\.", "").equals("Fx");
      }

      /** A program of okay-tiny: a Comp. */
      private boolean program(ExpressionTree part) {
        return type(part) instanceof DeclaredType made
            && ((TypeElement) made.asElement()).getQualifiedName().contentEquals("okay.tiny.Fx.Comp");
      }

      /** The handlers of a chain written down to top() or row(): their effects, and row()'s; false if not so. */
      private boolean chain(ExpressionTree handlers, List<TypeMirror> answered) {
        while (handlers instanceof MethodInvocationTree step) {
          Element made = trees.getElement(new TreePath(getCurrentPath(), step));
          if (!(made instanceof ExecutableElement method)
              || !(method.getEnclosingElement() instanceof TypeElement of)) {
            return false;
          }
          String name = method.getSimpleName().toString(), owner = of.getQualifiedName().toString();
          if (owner.equals("okay.tiny.Fx") && name.equals("top")) return true;
          if (owner.equals("okay.tiny.Fx") && name.equals("row")) {
            if (step.getTypeArguments().isEmpty()) return false;
            TreePath stays = new TreePath(getCurrentPath(), step.getTypeArguments().get(0));
            answered.addAll(effects(trees.getTypeMirror(stays)));
            return true;
          }
          if (!(owner.equals("okay.tiny.Fx.Handlers") && name.equals("handler")) || step.getArguments().size() != 1
              || !(type(step.getArguments().get(0)) instanceof DeclaredType handler)
              || handler.getTypeArguments().isEmpty()) {
            return false;
          }
          answered.add(handler.getTypeArguments().get(0));
          if (!(step.getMethodSelect() instanceof MemberSelectTree select)) return false;
          handlers = select.getExpression();
        }
        return false;
      }

      /** What a program asks: of a call of a method generic in its row, its bounds as declared; else its type's. */
      private List<TypeMirror> asked(ExpressionTree part) {
        if (part instanceof MethodInvocationTree made
            && trees.getElement(new TreePath(getCurrentPath(), made)) instanceof ExecutableElement method
            && method.getReturnType() instanceof DeclaredType gives && gives.getTypeArguments().size() == 2
            && gives.getTypeArguments().get(1) instanceof TypeVariable row
            && method.getTypeParameters().stream().anyMatch(p -> p.asType().equals(row))) {
          return effects(row);
        }
        TypeMirror type = type(part);
        if (type instanceof DeclaredType program && program.getTypeArguments().size() == 2) {
          return effects(program.getTypeArguments().get(1));
        }
        return List.of();
      }

      private TypeMirror type(Tree argument) {
        return trees.getTypeMirror(new TreePath(getCurrentPath(), argument));
      }

      /** The effects a row says: its bounds, each; none of Object. */
      private List<TypeMirror> effects(TypeMirror row) {
        List<TypeMirror> out = new ArrayList<>();
        if (row == null || row.getKind() == TypeKind.WILDCARD || row.getKind() == TypeKind.ERROR) return out;
        if (row instanceof TypeVariable variable) return effects(variable.getUpperBound());
        if (row instanceof IntersectionType both) {
          for (TypeMirror one : both.getBounds()) out.addAll(effects(one));
          return out;
        }
        if (row instanceof DeclaredType declared
            && !((TypeElement) declared.asElement()).getQualifiedName().contentEquals("java.lang.Object")) {
          out.add(row);
        }
        return out;
      }

      private boolean answers(List<TypeMirror> answered, TypeMirror asked) {
        for (TypeMirror effect : answered) {
          if (types.isSubtype(types.erasure(effect), types.erasure(asked))) return true;
        }
        return false;
      }

      private void said(Tree at, String what) {
        trees.printMessage(Diagnostic.Kind.ERROR, "okay-tiny: " + what, at, unit);
      }
    }.scan(type, null);
  }

  @Override public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
    return false;                                   // claims none: the check is made after attribution
  }
}
