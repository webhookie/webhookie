package com.hookiesolutions.webhookie.subscription.domain

import com.hookiesolutions.webhookie.common.model.dto.StatusUpdate
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionStatus
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.FIXED_TIME
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_ENTITY
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_TOPIC
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.objectId
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testApplicationDetails
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testBlockedSubscriptionMessage
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testCallbackDetails
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testSubscription
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testSubscriptionDTO
import com.mongodb.reactivestreams.client.MongoClients
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.data.mongodb.core.ReactiveMongoTemplate
import org.springframework.data.mongodb.core.SimpleReactiveMongoDatabaseFactory
import org.testcontainers.containers.MongoDBContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import reactor.test.StepVerifier
import java.time.Instant

@Testcontainers
@DisplayName("SubscriptionRepository Integration Tests")
class SubscriptionRepositoryIntegrationTest {

  companion object {
    @Container
    @JvmStatic
    val mongoDBContainer: MongoDBContainer = MongoDBContainer(DockerImageName.parse("mongo:5.0"))

    private lateinit var mongoTemplate: ReactiveMongoTemplate
    private lateinit var repository: SubscriptionRepository

    @BeforeAll
    @JvmStatic
    fun setUpAll() {
      val mongoClient = MongoClients.create(mongoDBContainer.replicaSetUrl)
      val factory = SimpleReactiveMongoDatabaseFactory(mongoClient, "webhookie-repo-test")
      mongoTemplate = ReactiveMongoTemplate(factory)
      repository = SubscriptionRepository(
        LoggerFactory.getLogger(SubscriptionRepository::class.java),
        mongoTemplate
      )
    }
  }

  @BeforeEach
  fun setUp() {
    mongoTemplate.dropCollection(Subscription::class.java).block()
    mongoTemplate.dropCollection(BlockedSubscriptionMessage::class.java).block()
  }

  @AfterEach
  fun tearDown() {
    mongoTemplate.dropCollection(Subscription::class.java).block()
    mongoTemplate.dropCollection(BlockedSubscriptionMessage::class.java).block()
  }

  @Nested
  @DisplayName("save and findById")
  inner class SaveAndFind {

    @Test
    fun `should save subscription and retrieve by id`() {
      val subscription = Subscription(
        TEST_TOPIC,
        testApplicationDetails(),
        testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.DRAFT, null, FIXED_TIME)
      )

      val saved = mongoTemplate.save(subscription).block()!!

      StepVerifier.create(repository.findById(saved.id!!))
        .expectNextMatches {
          it.topic == TEST_TOPIC && it.statusUpdate.status == SubscriptionStatus.DRAFT
        }
        .verifyComplete()
    }

    @Test
    fun `should return error when subscription not found`() {
      StepVerifier.create(repository.findById(objectId()))
        .expectError(com.hookiesolutions.webhookie.common.exception.EntityNotFoundException::class.java)
        .verify()
    }
  }

  @Nested
  @DisplayName("findDraftSubscription")
  inner class FindDraftSubscription {

    @Test
    fun `should find existing draft subscription by topic and callback`() {
      val callbackId = objectId()
      val callbackDetails = testCallbackDetails(callbackId = callbackId)
      val subscription = Subscription(
        TEST_TOPIC, testApplicationDetails(), callbackDetails,
        statusUpdate = StatusUpdate(SubscriptionStatus.DRAFT, null, FIXED_TIME)
      )
      mongoTemplate.save(subscription).block()

      StepVerifier.create(repository.findDraftSubscription(TEST_TOPIC, callbackId))
        .expectNextMatches {
          it.topic == TEST_TOPIC && it.callback.callbackId == callbackId
        }
        .verifyComplete()
    }

    @Test
    fun `should return empty when no draft exists`() {
      StepVerifier.create(repository.findDraftSubscription("nonexistent.topic", objectId()))
        .verifyComplete()
    }

    @Test
    fun `should not find non-draft subscription`() {
      val callbackId = objectId()
      val callbackDetails = testCallbackDetails(callbackId = callbackId)
      val subscription = Subscription(
        TEST_TOPIC, testApplicationDetails(), callbackDetails,
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      mongoTemplate.save(subscription).block()

      StepVerifier.create(repository.findDraftSubscription(TEST_TOPIC, callbackId))
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("findAuthorizedTopicSubscriptions")
  inner class FindAuthorizedTopicSubscriptions {

    @Test
    fun `should find activated subscriptions for topic and authorized entities`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val sub1 = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val sub2 = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.DRAFT, null, FIXED_TIME)
      )
      mongoTemplate.save(sub1).block()
      mongoTemplate.save(sub2).block()

      StepVerifier.create(
        repository.findAuthorizedTopicSubscriptions(TEST_TOPIC, setOf(TEST_ENTITY))
      )
        .expectNextMatches { it.statusUpdate.status == SubscriptionStatus.ACTIVATED }
        .verifyComplete()
    }

    @Test
    fun `should find both activated and blocked subscriptions`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val activatedSub = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val blockedSub = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.BLOCKED, "failed", FIXED_TIME)
      )
      mongoTemplate.save(activatedSub).block()
      mongoTemplate.save(blockedSub).block()

      StepVerifier.create(
        repository.findAuthorizedTopicSubscriptions(TEST_TOPIC, setOf(TEST_ENTITY))
          .collectList()
      )
        .expectNextMatches { it.size == 2 }
        .verifyComplete()
    }

    @Test
    fun `should return empty for unauthorized entities`() {
      val appDetails = testApplicationDetails(entity = "other-entity")
      val sub = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      mongoTemplate.save(sub).block()

      StepVerifier.create(
        repository.findAuthorizedTopicSubscriptions(TEST_TOPIC, setOf(TEST_ENTITY))
      )
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("statusUpdate")
  inner class StatusUpdateTests {

    @Test
    fun `should update subscription status when current status is valid`() {
      val subscription = Subscription(
        TEST_TOPIC, testApplicationDetails(), testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.DRAFT, null, FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!
      val newStatus = StatusUpdate.updateStatus(Instant.now(), SubscriptionStatus.VALIDATED)

      StepVerifier.create(
        repository.statusUpdate(
          saved.id!!,
          newStatus,
          listOf(SubscriptionStatus.DRAFT, SubscriptionStatus.VALIDATED)
        )
      )
        .expectNextMatches { it.statusUpdate.status == SubscriptionStatus.VALIDATED }
        .verifyComplete()
    }

    @Test
    fun `should return empty when current status is not in valid list`() {
      val subscription = Subscription(
        TEST_TOPIC, testApplicationDetails(), testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!
      val newStatus = StatusUpdate.updateStatus(Instant.now(), SubscriptionStatus.VALIDATED)

      StepVerifier.create(
        repository.statusUpdate(
          saved.id!!,
          newStatus,
          listOf(SubscriptionStatus.DRAFT)
        )
      )
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("Blocked Subscription Messages")
  inner class BlockedMessages {

    @Test
    fun `should save and find blocked subscription messages`() {
      val subId = objectId()
      val dto = testSubscriptionDTO(subscriptionId = subId)
      val bsm = BlockedSubscriptionMessage(
        spanId = objectId(),
        consumerMessage = com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testConsumerMessage(),
        subscription = dto,
        totalNumberOfTries = 3,
        blockedDetails = StatusUpdate(SubscriptionStatus.BLOCKED, "callback failed", FIXED_TIME)
      )

      val saved = mongoTemplate.save(bsm).block()!!

      StepVerifier.create(repository.findAllBlockedMessagesForSubscription(subId))
        .expectNextMatches { it.subscription.subscriptionId == subId }
        .verifyComplete()
    }

    @Test
    fun `should delete blocked subscription message`() {
      val bsm = testBlockedSubscriptionMessage()
      val saved = mongoTemplate.save(bsm).block()!!

      StepVerifier.create(repository.deleteBlockedSubscriptionMessage(saved))
        .expectNextMatches { it.deletedCount == 1L }
        .verifyComplete()
    }

    @Test
    fun `should return empty when no blocked messages exist`() {
      StepVerifier.create(repository.findAllBlockedMessagesForSubscription(objectId()))
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("suspendAllFor")
  inner class SuspendAllFor {

    @Test
    fun `should suspend all subscriptions for given topics`() {
      val sub1 = Subscription(
        "topic.one", testApplicationDetails(), testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val sub2 = Subscription(
        "topic.two", testApplicationDetails(), testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val sub3 = Subscription(
        "topic.three", testApplicationDetails(), testCallbackDetails(callbackId = objectId()),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      mongoTemplate.save(sub1).block()
      mongoTemplate.save(sub2).block()
      mongoTemplate.save(sub3).block()

      val suspendStatus = StatusUpdate.suspended(Instant.now(), "API deleted")

      StepVerifier.create(repository.suspendAllFor(listOf("topic.one", "topic.two"), suspendStatus))
        .expectNextMatches { it.t1 == 2L && it.t2 == 2L }
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("countActiveSubscriptionsByCallbackId")
  inner class CountActiveSubscriptions {

    @Test
    fun `should count active subscriptions by callback id`() {
      val callbackId = objectId()
      val activeSub = Subscription(
        TEST_TOPIC, testApplicationDetails(), testCallbackDetails(callbackId = callbackId),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val draftSub = Subscription(
        "other.topic", testApplicationDetails(), testCallbackDetails(callbackId = callbackId),
        statusUpdate = StatusUpdate(SubscriptionStatus.DRAFT, null, FIXED_TIME)
      )
      mongoTemplate.save(activeSub).block()
      mongoTemplate.save(draftSub).block()

      StepVerifier.create(repository.countActiveSubscriptionsByCallbackId(callbackId))
        .expectNext(1L)
        .verifyComplete()
    }
  }
}
