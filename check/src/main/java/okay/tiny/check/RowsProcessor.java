package okay.tiny.check;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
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
 * Says plainly, beside javac's words, which effect is left where javac refuses handlers put by {@code Has} or a
 * program run: javac's own words are of inference variables and captures. It refuses nothing javac compiles — what
 * is put is checked by javac alone ({@code Has}: what it answers is a capture no type argument can say).
 *
 * <p>Said: a run of a program that asks something ({@code Fx.run}); a step whose handler's clauses ask what no
 * handler put around it answers; {@code has.handle(part)} of a part that asks more than is answered and stays;
 * {@code Has.as} of a class that names an effect no handler put answers, or of handlers one of which changes the
 * type of the part; a run of what an application keeps ({@code Has.Named}) of a program that asks what it does not
 * name.
 *
 * <p>Only the public API of javac (com.sun.source): no {@code --add-exports}. It claims no annotation, so other
 * processors see them all. Where annotations are processed at all, javac's {@code -Xlint:processing} warns of those
 * no processor claimed (JUnit's, say) — whatever the processors are said to be of: under {@code -Werror}, add
 * {@code -Xlint:-processing}. javac starts no processor after one that claims every annotation ("*", true). A javac
 * that is not javac (no JavacTask) is left alone.
 */
@SupportedAnnotationTypes("*")
public final class RowsProcessor extends AbstractProcessor {
  /** Made by javac, from the processor path. */
  public RowsProcessor() {}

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

  // Has<R, P, Z, A, B>: what stays, what was answered before the last, what is answered, the part's, the whole's
  private static final int STAYS = 0, ANSWERED = 2, PART = 3, WHOLE = 4;

  private static void check(Trees trees, Types types, TreePath type, CompilationUnitTree unit, Set<Tree> seen) {
    new TreePathScanner<Void, Void>() {
      @Override public Void visitClass(ClassTree inner, Void none) {
        seen.add(inner);                            // a class inside: checked with this one, not again
        return super.visitClass(inner, none);
      }

      @Override public Void visitMethodInvocation(MethodInvocationTree call, Void none) {
        said(call);
        return super.visitMethodInvocation(call, none);
      }

      /**
       * A call javac refuses may be of no method: each is known by its name and by the type of what it is called on.
       * What a program asks is the bounds of the row of the method that made it, as declared.
       */
      private void said(MethodInvocationTree call) {
        List<? extends ExpressionTree> args = call.getArguments();
        String name = call.getMethodSelect() instanceof MemberSelectTree select ? select.getIdentifier().toString()
            : call.getMethodSelect() instanceof IdentifierTree named ? named.getName().toString() : "";
        ExpressionTree on = call.getMethodSelect() instanceof MemberSelectTree select ? select.getExpression() : null;
        if (args.size() == 2 && of(type(args.get(0)), "okay.tiny.Has") instanceof DeclaredType in) {
          step(name, in, args.get(1));
        } else if (args.size() == 1 && name.equals("handle") && on != null
            && of(type(on), "okay.tiny.Has") instanceof DeclaredType has) {
          List<TypeMirror> answered = effects(arg(has, ANSWERED));
          answered.addAll(effects(arg(has, STAYS)));
          left(args.get(0), asked(args.get(0)), answered, "no handler put answers");
        } else if (!args.isEmpty() && (name.equals("run") || name.equals("future") || name.equals("later"))
            && on != null && of(type(on), "okay.tiny.Has.Named") != null
            && types.asElement(type(on)) instanceof TypeElement kept && !kept.getTypeParameters().isEmpty()) {
          // what the class names: the bound of its type parameter (held as Shop<?>, the argument says nothing)
          left(args.get(0), asked(args.get(0)), effects(kept.getTypeParameters().get(0).asType()),
              kept.getSimpleName() + " does not name");
        } else if (args.size() <= 2 && !args.isEmpty() && name.equals("run") && ofFx(call) && program(args.get(0))) {
          // run(program, handler): the handler's effect is answered; run(program, see): none is
          List<TypeMirror> answered = args.size() == 2 && of(type(args.get(1)), "okay.tiny.Fx.Handler")
              instanceof DeclaredType handler && arg(handler, 0) != null ? List.of(arg(handler, 0)) : List.of();
          left(args.get(0), asked(args.get(0)), answered, "no handler answers");
        }
      }

      /** A step of a chain of Has: {@code Has.as(p, Kept::new)}, or a put of a handler a call makes. */
      private void step(String name, DeclaredType in, ExpressionTree made) {
        List<TypeMirror> answered = effects(arg(in, ANSWERED));
        if (name.equals("as") && made instanceof MemberReferenceTree named
            && trees.getElement(new TreePath(getCurrentPath(), named.getQualifierExpression())) instanceof TypeElement
                kept && !kept.getTypeParameters().isEmpty()) {
          List<TypeMirror> missing = missing(answered, effects(kept.getTypeParameters().get(0).asType()));
          if (!missing.isEmpty()) {
            error(made, kept.getSimpleName() + " names " + names(missing) + ", which no handler put answers: put "
                + (missing.size() == 1 ? "its handler" : "theirs"));
          }
          TypeMirror part = arg(in, PART), whole = arg(in, WHOLE);
          if (part != null && whole != null && !types.isSameType(part, whole)) {
            error(made, "a handler put changes the type of the part (" + shortly(part) + " to " + shortly(whole)
                + "): what is kept is run for programs of every type, so its handlers keep it");
          }
        } else if (made instanceof MethodInvocationTree handler
            && trees.getElement(new TreePath(getCurrentPath(), handler)) instanceof ExecutableElement maker
            && maker.getReturnType() instanceof DeclaredType gives && gives.getTypeArguments().size() == 4
            && gives.getTypeArguments().get(3) instanceof TypeVariable row
            && maker.getTypeParameters().stream().anyMatch(p -> p.asType().equals(row))) {
          List<TypeMirror> missing = missing(answered, effects(row));
          if (!missing.isEmpty()) {
            error(made, made + " asks " + names(missing) + ", which no handler put around it answers: put "
                + (missing.size() == 1 ? "its handler" : "theirs") + " before it");
          }
        }
      }

      /** What the part asks that is not answered, said at it. */
      private void left(ExpressionTree part, List<TypeMirror> asked, List<TypeMirror> answered, String which) {
        List<TypeMirror> missing = missing(answered, asked);
        if (!missing.isEmpty()) {
          error(part, part + " asks " + names(missing) + ", which " + which + ": put "
              + (missing.size() == 1 ? "its handler" : "theirs"));
        }
      }

      /** Fx's run: run(..) imported, or Fx.run(..). */
      private boolean ofFx(MethodInvocationTree call) {
        return call.getMethodSelect() instanceof IdentifierTree
            || call.getMethodSelect() instanceof MemberSelectTree select
                && select.getExpression().toString().replaceAll(".*\\.", "").equals("Fx");
      }

      /** A program of okay-tiny: a Comp. */
      private boolean program(ExpressionTree part) {
        return of(type(part), "okay.tiny.Fx.Comp") != null;
      }

      /** The type, or its supertype, that is of this class: null where none is. */
      private DeclaredType of(TypeMirror type, String name) {
        if (!(type instanceof DeclaredType declared)) return null;
        if (((TypeElement) declared.asElement()).getQualifiedName().contentEquals(name)) return declared;
        for (TypeMirror above : types.directSupertypes(type)) {
          DeclaredType found = of(above, name);
          if (found != null) return found;
        }
        return null;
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
        if (of(type(part), "okay.tiny.Fx.Comp") instanceof DeclaredType program) {
          return effects(arg(program, 1));
        }
        return List.of();
      }

      /** A type argument; none of a raw type. */
      private TypeMirror arg(DeclaredType type, int i) {
        return type.getTypeArguments().size() > i ? type.getTypeArguments().get(i) : null;
      }

      private TypeMirror type(Tree tree) { return trees.getTypeMirror(new TreePath(getCurrentPath(), tree)); }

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

      private List<TypeMirror> missing(List<TypeMirror> answered, List<TypeMirror> asked) {
        List<TypeMirror> out = new ArrayList<>();
        for (TypeMirror one : asked) {
          if (answered.stream().noneMatch(e -> types.isSubtype(types.erasure(e), types.erasure(one)))) out.add(one);
        }
        return out;
      }

      private String names(List<TypeMirror> effects) {
        StringBuilder out = new StringBuilder();
        for (TypeMirror one : effects) {
          out.append(out.length() == 0 ? "" : ", ").append(types.asElement(one).getSimpleName());
        }
        return out.toString();
      }

      /** A type without the names of its packages. */
      private String shortly(TypeMirror type) { return type.toString().replaceAll("\\b[a-z][\\w]*\\.", ""); }

      private void error(Tree at, String what) {
        trees.printMessage(Diagnostic.Kind.ERROR, "okay-tiny: " + what, at, unit);
      }
    }.scan(type, null);
  }

  @Override public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
    return false;                                   // claims none: the check is made after attribution
  }
}
