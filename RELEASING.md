# Releasing

Releases are a Maven repository on GitHub Pages: the `gh-pages` branch, its `maven/` directory, served at
https://okay-effects.github.io/okay-tiny/maven. No account and no token is needed to use it, only a repository.
Five artifacts, each with its sources and its javadoc: `io.github.okay-effects:okay-tiny`, which has no
dependency; `okay-tiny-check` (the annotation processor that refuses a handler put with its type arguments
written), which has none either; `okay-tiny-direct` (the plugin of javac for direct style, and the check with it),
`okay-tiny-spring` (a transaction around a part of a program, observers; Spring is the application's) and
`okay-tiny-sugar` (an annotation processor, optional sugar), which depend on the library alone. And the Gradle plugin of direct style, `io.github.okay-effects.direct`: its
artifact `okay-tiny-gradle-plugin` and its marker `io.github.okay-effects.direct.gradle.plugin`, which Gradle finds
by the plugin's id — written by the same `publishAllPublicationsToPagesRepository`.

While nobody depends on a version, a fix is released as that version again: the tag is moved and the files on
`gh-pages` are replaced. A new number is for a change somebody would have to adapt to.

## Making one

1. On `master`, everything green: `./gradlew test javadoc`, and what is Spring's on the other line of Spring
   Boot as well: `./gradlew :spring:test :spring-sample:test -PspringBoot=4.2.0`; and the plugin run by a later
   JDK's javac: `./gradlew :direct:test -PjavacJdk=26`. CI runs all three.

2. The version: `version` in `build.gradle.kts` and in the README's Install; committed, tagged (`v0.1.0`).

3. The repository written into `build/pages-maven/`:

   ```sh
   rm -rf build/pages-maven
   ./gradlew publishAllPublicationsToPagesRepository
   ```

   The POM names no dependency, no SNAPSHOT and no `file:` repository.

4. Onto `gh-pages`, under `maven/`:

   ```sh
   # the first time: git worktree add --orphan -b gh-pages /tmp/okay-tiny-pages
   git worktree add /tmp/okay-tiny-pages gh-pages
   mkdir -p /tmp/okay-tiny-pages/maven
   rsync -a build/pages-maven/ /tmp/okay-tiny-pages/maven/
   touch /tmp/okay-tiny-pages/.nojekyll
   git -C /tmp/okay-tiny-pages add -A
   git -C /tmp/okay-tiny-pages commit -m "release 0.1.0"
   git -C /tmp/okay-tiny-pages push origin gh-pages
   git push origin v0.1.0
   ```

   The first time, GitHub Pages is turned on for the branch `gh-pages`.

5. Checked as a stranger would: a new Gradle project with an empty home (`--gradle-user-home <temp>`) that names
   only the Pages URL, runs a program with an effect of its own, one of `Std`'s and an observer.
