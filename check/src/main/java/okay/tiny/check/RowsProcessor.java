package okay.tiny.check;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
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
 * Refuses a handler put with its type arguments written — {@code Fx.<B>top().<R, A>handler(h)}, {@code Boundary}'s
 * {@code handler} — in every file javac compiles with it.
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
  static final Set<String> PUT = Set.of("okay.tiny.Fx.Handlers", "okay.tiny.Boundary");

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
    // the library's own: its run of several handlers writes their arguments, and each such run is checked below
    if (trees.getElement(type) instanceof TypeElement of
        && of.getQualifiedName().contentEquals("okay.tiny.Fx")) {
      return;
    }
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
        if (call.getArguments().size() >= 3) several(call);
        if (call.getArguments().size() == 1) handled(call);
        return super.visitMethodInvocation(call, none);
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
        } else if (!(name.equals("run") && (owner == null ? program(part) : owner.equals("okay.tiny.Fx")))) {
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

      /**
       * Fx.run(part, h1, h2, ..), h1 the outermost: javac inferred the set inside the handlers with the program, so
       * here, as the chain of handler(..) would: the program asks no effect that none of them answers, and the
       * clauses of each ask none that none of those around it answers.
       */
      private void several(MethodInvocationTree call) {
        Element method = trees.getElement(getCurrentPath());
        if (method == null || !method.getSimpleName().contentEquals("run")
            || !(method.getEnclosingElement() instanceof TypeElement of)
            || !of.getQualifiedName().contentEquals("okay.tiny.Fx")) {
          return;
        }
        List<TypeMirror> answered = new ArrayList<>();
        for (int i = 1; i < call.getArguments().size(); i++) {
          TypeMirror handler = type(call.getArguments().get(i));
          if (!(handler instanceof DeclaredType given) || given.getTypeArguments().size() != 4) return;
          // what its clauses ask: of those around it
          for (TypeMirror asked : effects(given.getTypeArguments().get(3))) {
            if (!answers(answered, asked)) {
              said(call.getArguments().get(i), "the clauses of this handler ask " + asked
                  + ", which no handler around it answers");
            }
          }
          answered.add(given.getTypeArguments().get(0));
        }
        TypeMirror part = type(call.getArguments().get(0));
        if (!(part instanceof DeclaredType program) || program.getTypeArguments().size() != 2) return;
        for (TypeMirror asked : effects(program.getTypeArguments().get(1))) {
          if (!answers(answered, asked)) {
            said(call.getArguments().get(0), "this program asks " + asked + ", which none of the handlers answers");
          }
        }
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
