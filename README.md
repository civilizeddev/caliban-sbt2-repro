# caliban-codegen-sbt + sbt 2: cold build fails to pick up generated client code

Minimal reproducer for `CompileTimeCalibanPlugin` breaking on **cold builds** under sbt 2.

> **Update (2026-07-03):** the cold-first-build failure below is fixed upstream by
> [ghostdogpr/caliban#3011](https://github.com/ghostdogpr/caliban/pull/3011) (`runMain` → `fgRunMain`),
> verified with `caliban-codegen-sbt 3.1.3+3-454ce30a-SNAPSHOT` — see [Fix verification](#fix-verification).
> A second failure mode (generation cache-skipped when outputs are gone) still reproduces with the
> snapshot — see [Failure mode 2](#failure-mode-2-generation-cache-skipped-when-outputs-are-gone).

## Setup

- sbt 2.0.1 (runner script 2.0.0)
- caliban-codegen-sbt 3.1.3 / caliban 3.1.3
- Scala 3.8.3
- Observed on macOS (OpenJDK 26)

Two subprojects, mirroring the documented `CompileTimeCalibanPlugin` setup:

- `server` — `CompileTimeCalibanServerPlugin`, one tiny GraphQL API (`example.Resolvers.api`)
- `client` — `CompileTimeCalibanClientPlugin` with `ctCalibanClientsVersionedCode := false`;
  `Main.scala` imports the generated `example.graphql.Client`

## Reproduce

```
sbt client/compile   # 1st run on a fresh clone: FAILS
sbt client/compile   # 2nd run: SUCCEEDS
```

First run (abridged):

```
[info] ctCalibanClient - Starting to generate...
[info] running (fork) caliban.generator.CalibanClientGenerator_0 <repo>/target/out/jvm/scala-3.8.3/client/src_managed/main
[info] ctCalibanClient - Generation done!
[info] compiling 1 Scala source to <repo>/target/out/jvm/scala-3.8.3/client/classes ...
[error] -- [E008] Not Found Error: <repo>/client/src/main/scala/example/Main.scala:3:15
[error] 3 |import example.graphql.Client
[error]   |       value graphql is not a member of example
[error] (client / Compile / compileIncremental) Compilation failed
```

Second run:

```
[info] compiling 2 Scala sources to <repo>/target/out/jvm/scala-3.8.3/client/classes ...
[success]
```

Note **"compiling 1 Scala source"** vs **"compiling 2 Scala sources"**: on the first run the
generator does execute and `Client.scala` *is* on disk afterwards
(`target/out/.../client/src_managed/main/example/graphql/Client.scala`), but it is not part of
the same pass's compilation sources. One-shot environments (CI) therefore always fail.

<details>
<summary><b>Analysis</b> (our reading of the plugin + a root-cause hypothesis — click to expand)</summary>

What `ctCalibanClientGenerate` (registered as a `Compile / sourceGenerators` entry) does:

1. snapshot the output directory (*before*)
2. fork `(serverProject / runMain) caliban.generator.CalibanClientGenerator_0 <outDir>` —
   the generator process writes `Client.scala`
3. snapshot again (*after*) and return `after diff before` as the generated-sources list
4. delete the consumed server-side generator source and `metadata` file
5. the whole task is wrapped in the plugin's own `cached(trackedSettings)` helper

This relies on sbt 1's synchronous `runMain` semantics: step 2 completes before step 3 runs,
and the returned list feeds the same compilation.

**What changed in sbt 2 (hypothesis for the root cause):** `run`/`runMain` are executed through
the new worker infrastructure, and their result type is now effectively
`Unit | sbt.internal.worker.ClientJobParams` (a job handle) — i.e. the task can complete before
the forked process finishes. If the *after* snapshot (step 3) races the generator process, the
diff is empty, the source generator contributes nothing to this pass ("compiling **1** source"),
and the file written moments later is only picked up by the next invocation
("compiling **2** sources").

Confirmed facts vs. hypothesis:

- Confirmed: the log/file evidence above; the plugin's diff/delete/cached implementation;
  sbt 2's `Unit | ClientJobParams` result type for run-style tasks (surfaced as a compile error
  when we wrapped `runMain` in a cached task in a larger build).
- Hypothesis (most consistent explanation): the after-snapshot races the worker-executed fork.

</details>

## Additional failure mode seen in a larger build

In a bigger multi-module build we also hit, on later cold-ish builds:

```
Error: Could not find or load main class caliban.generator.CalibanClientGenerator_0
```

Step 4 above deletes the server-side generator source after consuming it; when sbt 2's task
caching then skips the server-side regeneration (its inputs did not change), the next client
generation forks a main class that no longer exists on the server classpath.

## Fix verification

[ghostdogpr/caliban#3011](https://github.com/ghostdogpr/caliban/pull/3011) (merged as `454ce30a`)
switches the plugin from `runMain` to `fgRunMain`, restoring synchronous generation under sbt 2.
This branch pins the snapshot containing the fix:

```scala
// project/plugins.sbt
resolvers += "Central Snapshots" at "https://central.sonatype.com/repository/maven-snapshots/"
addSbtPlugin("com.github.ghostdogpr" % "caliban-codegen-sbt" % "3.1.3+3-454ce30a-SNAPSHOT")
```

Results (macOS, same environment as above):

```
sbt client/compile   # 1st run from a clean state: SUCCEEDS — "compiling 2 Scala sources"
sbt client/compile   # 2nd run: SUCCEEDS
sbt client/run       # prints GraphQLRequest(query{hello},Map())
```

- Cold `client/compile` now succeeds on the first run (verified twice from a clean state);
  the generated `Client.scala` is compiled **in the same pass** ("compiling 2 Scala sources",
  previously "compiling 1 Scala source" + failure).
- The generation log changes from `running (fork) caliban.generator.CalibanClientGenerator_0 ...`
  to `running caliban.generator.CalibanClientGenerator_0 ...`, confirming the plugin now goes
  through the synchronous foreground-run path.
- The generated client matches the server schema and works at runtime.

## Failure mode 2: generation cache-skipped when outputs are gone

The `fgRunMain` fix covers the cold *first* build. A second failure mode remains with
`3.1.3+3-454ce30a-SNAPSHOT`, caused by the plugin's `cached(trackedSettings)` wrapper tracking
inputs only — it never validates that its previously-generated outputs still exist:

```
sbt client/compile                          # succeeds (plugin cache + sbt 2 ActionCache populated)
rm -rf target/out/jvm/scala-3.8.3/client    # drop the client module outputs only — caches survive
sbt client/compile                          # FAILS: generation skipped
sbt client/compile                          # FAILS: cached failure replayed
```

First rerun (abridged) — note there is **no** `running caliban.generator...` line between
"Starting to generate" and "Generation done": the generator is never forked, so `Client.scala` is
never rewritten:

```
[info] ctCalibanClient - Starting to generate...
[info] compiling 1 Scala source to <repo>/target/out/jvm/scala-3.8.3/server/classes ...
[info] ctCalibanClient - Generation done!
[info] compiling 1 Scala source to <repo>/target/out/jvm/scala-3.8.3/client/classes ...
[error] 3 |import example.graphql.Client
[error]   |       value graphql is not a member of example
```

Second rerun — sbt 2's ActionCache replays the cached compile failure without re-attempting
generation at all, so the state never self-heals; only breaking the caches manually recovers:

```
[error] sbt.util.CachedCompileFailure$$anon$1: Compilation failed
[error]   at sbt.util.ActionCache$.cache(ActionCache.scala:181)
```

This is reachable in practice because sbt 2 keeps task caches outside the module output directory
(module outputs under `target/out/<platform>/scala-*/<module>/`, task caches at the build level),
so cached-CI and partial-clean scenarios produce exactly this state. On sbt 1 the plugin cache
lived inside the module's own `target/`, so cache and outputs always died together — the
input-only cache was safe by accident. The `Could not find or load main class` failure documented
above is the sibling of this: the same cache-vs-disk divergence, hitting the consumed-then-deleted
server-side generator instead of the client output.

Possible directions:

- validate outputs before honoring the cache (`Tracked.outputChanged` / `FilesInfo.exists` style),
  on the server-side generator source as well, so the delete-after-consume path also recovers
- or make generation a pure inputs→outputs task — fork a stable caliban-tools main with the server
  classpath and pass the settings as arguments (the synthesized `CalibanClientGenerator_0` is a
  one-line wrapper anyway), and declare the generated files as task outputs on sbt 2 so cache hits
  re-materialize them
