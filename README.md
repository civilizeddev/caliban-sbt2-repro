# caliban-codegen-sbt + sbt 2: cold build fails to pick up generated client code

Minimal reproducer for `CompileTimeCalibanPlugin` breaking on **cold builds** under sbt 2.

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

First run output (abridged):

```
[info] running (fork) caliban.generator.CalibanClientGenerator_0 .../client/src_managed/main
[info] ctCalibanClient - Generation done!
[error] -- [E008] Not Found Error: .../client/src/main/scala/example/Main.scala:3:15
[error] 3 |import example.graphql.Client
[error]   |       ^^^^^^^^^^^^^^^
[error]   |       value graphql is not a member of example
[error] (client / Compile / compileIncremental) Compilation failed
```

The generator **does** run and `Client.scala` **is** written to
`target/out/.../client/src_managed/main/example/graphql/Client.scala`, but the same
`compile` invocation does not include the freshly generated source. The second invocation
picks it up and succeeds. One-shot environments (CI) therefore always fail.

## Additional failure mode seen in a larger build

In a bigger multi-module build we also hit, on subsequent cold-ish builds:

```
Error: Could not find or load main class caliban.generator.CalibanClientGenerator_0
```

`ctCalibanClientGenerate` deletes the server-side generator source and `metadata` after
consuming them; when sbt 2's task caching then skips the server-side regeneration, the next
client generation forks a main class that no longer exists on the server classpath.
