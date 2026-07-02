package example

import example.graphql.Client

object Main {
  def main(args: Array[String]): Unit =
    println(Client.Query.hello.toGraphQL())
}
