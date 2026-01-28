package com.hookiesolutions.webhookie.support

import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.MongoDBContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers
abstract class MongoTestContainer {
  companion object {
    @Container
    @JvmStatic
    private val mongo = MongoDBContainer("mongo:5.0.13")

    @JvmStatic
    @DynamicPropertySource
    fun mongoProperties(registry: DynamicPropertyRegistry) {
      registry.add("spring.data.mongodb.uri") { mongo.replicaSetUrl }
    }
  }
}
