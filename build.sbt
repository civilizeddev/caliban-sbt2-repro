ThisBuild / scalaVersion := "3.8.3"
ThisBuild / resolvers += "Central Snapshots" at "https://central.sonatype.com/repository/maven-snapshots/"

lazy val server = (project in file("server"))
  .enablePlugins(CompileTimeCalibanServerPlugin)
  .settings(
    libraryDependencies += "com.github.ghostdogpr" %% "caliban" % "3.1.3",
    Compile / ctCalibanServer / ctCalibanServerSettings :=
      Seq(
        "example.Resolvers.api" ->
          ClientGenerationSettings(
            packageName = "example.graphql",
            clientName = "Client"
          )
      )
  )

lazy val client = (project in file("client"))
  .enablePlugins(CompileTimeCalibanClientPlugin)
  .settings(
    Compile / ctCalibanClient / ctCalibanClientsSettings := Seq(server),
    Compile / ctCalibanClient / ctCalibanClientsVersionedCode := false
  )
