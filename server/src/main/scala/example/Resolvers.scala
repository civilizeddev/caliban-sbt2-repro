package example

import caliban.*
import caliban.schema.Schema.auto.*

object Resolvers {
  case class Query(hello: String)

  val api: GraphQL[Any] = graphQL(RootResolver(Query("world")))
}
