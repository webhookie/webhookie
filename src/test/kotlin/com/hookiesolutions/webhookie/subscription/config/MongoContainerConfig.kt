package com.hookiesolutions.webhookie.subscription.config

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.data.mongodb.core.ReactiveMongoTemplate
import org.springframework.data.mongodb.core.SimpleReactiveMongoDatabaseFactory
import com.mongodb.reactivestreams.client.MongoClients
import org.testcontainers.containers.MongoDBContainer
import org.testcontainers.utility.DockerImageName

@TestConfiguration
class MongoContainerConfig {

  companion object {
    val mongoDBContainer: MongoDBContainer = MongoDBContainer(DockerImageName.parse("mongo:5.0"))
      .apply { start() }
  }

  @Bean
  fun reactiveMongoTemplate(): ReactiveMongoTemplate {
    val connectionString = mongoDBContainer.replicaSetUrl
    val mongoClient = MongoClients.create(connectionString)
    val factory = SimpleReactiveMongoDatabaseFactory(mongoClient, "webhookie-test")
    return ReactiveMongoTemplate(factory)
  }
}
