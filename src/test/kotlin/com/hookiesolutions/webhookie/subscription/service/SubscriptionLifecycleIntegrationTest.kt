package com.hookiesolutions.webhookie.subscription.service

import com.hookiesolutions.webhookie.common.model.dto.StatusUpdate
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionStatus
import com.hookiesolutions.webhookie.common.model.dto.WebhookApiDetails
import com.hookiesolutions.webhookie.common.service.IdGenerator
import com.hookiesolutions.webhookie.common.service.TimeMachine
import com.hookiesolutions.webhookie.security.service.SecurityHandler
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.FIXED_TIME
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_ENTITY
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_TOPIC
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_USER_EMAIL
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.objectId
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testApplicationDetails
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testBlockedSubscriptionMessage
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testCallbackDetails
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testConsumerMessage
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testSubscriptionDTO
import com.hookiesolutions.webhookie.subscription.domain.Application
import com.hookiesolutions.webhookie.subscription.domain.ApplicationRepository
import com.hookiesolutions.webhookie.subscription.domain.BlockedSubscriptionMessage
import com.hookiesolutions.webhookie.subscription.domain.BlockedSubscriptionMessageRepository
import com.hookiesolutions.webhookie.subscription.domain.Subscription
import com.hookiesolutions.webhookie.subscription.domain.SubscriptionRepository
import com.hookiesolutions.webhookie.subscription.domain.callback.Callback
import com.hookiesolutions.webhookie.subscription.domain.callback.CallbackRepository
import com.hookiesolutions.webhookie.subscription.service.factory.ConversionsFactory
import com.hookiesolutions.webhookie.subscription.service.model.subscription.CreateSubscriptionRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.ReasonRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.VerifySubscriptionRequest
import com.hookiesolutions.webhookie.subscription.service.state.ClosedWebhookSubscriptionStateManager
import com.hookiesolutions.webhookie.subscription.service.state.OpenWebhookSubscriptionStateManager
import com.hookiesolutions.webhookie.subscription.service.state.SubscriptionStateManager
import com.hookiesolutions.webhookie.subscription.service.verifier.SubscriptionVerifier
import com.hookiesolutions.webhookie.webhook.service.WebhookApiServiceDelegate
import com.mongodb.reactivestreams.client.MongoClients
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import org.slf4j.LoggerFactory
import org.springframework.data.mongodb.core.ReactiveMongoTemplate
import org.springframework.data.mongodb.core.SimpleReactiveMongoDatabaseFactory
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import org.springframework.integration.channel.DirectChannel
import org.springframework.messaging.MessageChannel
import org.testcontainers.containers.MongoDBContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import reactor.core.publisher.Mono
import reactor.test.StepVerifier
import java.time.Instant

@Testcontainers
@ExtendWith(MockitoExtension::class)
@DisplayName("Subscription Lifecycle Integration Test")
class SubscriptionLifecycleIntegrationTest {

  companion object {
    @Container
    @JvmStatic
    val mongoDBContainer: MongoDBContainer = MongoDBContainer(DockerImageName.parse("mongo:5.0"))

    private lateinit var mongoTemplate: ReactiveMongoTemplate
    private lateinit var subscriptionRepository: SubscriptionRepository
    private lateinit var callbackRepository: CallbackRepository
    private lateinit var applicationRepository: ApplicationRepository
    private lateinit var bsmRepository: BlockedSubscriptionMessageRepository

    @BeforeAll
    @JvmStatic
    fun setUpAll() {
      val mongoClient = MongoClients.create(mongoDBContainer.replicaSetUrl)
      val factory = SimpleReactiveMongoDatabaseFactory(mongoClient, "webhookie-lifecycle-test")
      mongoTemplate = ReactiveMongoTemplate(factory)
      subscriptionRepository = SubscriptionRepository(
        LoggerFactory.getLogger(SubscriptionRepository::class.java),
        mongoTemplate
      )
      callbackRepository = CallbackRepository(mongoTemplate)
      applicationRepository = ApplicationRepository(mongoTemplate)
      bsmRepository = BlockedSubscriptionMessageRepository(mongoTemplate)
    }
  }

  @Mock private lateinit var securityHandler: SecurityHandler
  @Mock private lateinit var signor: SubscriptionSignor
  @Mock private lateinit var subscriptionVerifier: SubscriptionVerifier
  @Mock private lateinit var webhookServiceDelegate: WebhookApiServiceDelegate

  private lateinit var service: SubscriptionService
  private lateinit var stateManager: SubscriptionStateManager
  private lateinit var timeMachine: TimeMachine
  private lateinit var conversionsFactory: ConversionsFactory

  private val unblockedChannel: MessageChannel = DirectChannel()
  private val activatedChannel: MessageChannel = DirectChannel()
  private val deactivatedChannel: MessageChannel = DirectChannel()

  @BeforeEach
  fun setUp() {
    mongoTemplate.dropCollection(Subscription::class.java).block()
    mongoTemplate.dropCollection(Callback::class.java).block()
    mongoTemplate.dropCollection(Application::class.java).block()
    mongoTemplate.dropCollection(BlockedSubscriptionMessage::class.java).block()

    timeMachine = TimeMachine()
    conversionsFactory = ConversionsFactory(IdGenerator(), timeMachine)
    stateManager = SubscriptionStateManager(
      webhookServiceDelegate,
      OpenWebhookSubscriptionStateManager(),
      ClosedWebhookSubscriptionStateManager()
    )

    service = SubscriptionService(
      LoggerFactory.getLogger(SubscriptionService::class.java),
      securityHandler,
      timeMachine,
      signor,
      conversionsFactory,
      subscriptionRepository,
      bsmRepository,
      callbackRepository,
      applicationRepository,
      stateManager,
      subscriptionVerifier,
      unblockedChannel,
      activatedChannel,
      deactivatedChannel,
      webhookServiceDelegate
    )
  }

  @AfterEach
  fun tearDown() {
    mongoTemplate.dropCollection(Subscription::class.java).block()
    mongoTemplate.dropCollection(Callback::class.java).block()
    mongoTemplate.dropCollection(Application::class.java).block()
    mongoTemplate.dropCollection(BlockedSubscriptionMessage::class.java).block()
  }

  private fun seedApplicationAndCallback(): Pair<Application, Callback> {
    val application = Application("Lifecycle Test App", "Test", TEST_ENTITY, setOf(TEST_USER_EMAIL))
    val savedApp = mongoTemplate.save(application).block()!!
    val callback = Callback("Lifecycle Callback", savedApp.id!!, HttpMethod.POST, "https://example.com/webhook")
    val savedCallback = mongoTemplate.save(callback).block()!!
    return Pair(savedApp, savedCallback)
  }

  @Nested
  @DisplayName("Webhook Delivery and Failed Callback")
  inner class WebhookDeliveryAndFailure {

    @Test
    fun `should find active subscriptions for incoming consumer message`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val callbackDetails = testCallbackDetails()
      val subscription = Subscription(
        TEST_TOPIC, appDetails, callbackDetails,
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!

      val consumerMessage = testConsumerMessage(topic = TEST_TOPIC, authorizedSubscribers = setOf(TEST_ENTITY))

      StepVerifier.create(service.findSubscriptionsFor(consumerMessage))
        .expectNextMatches {
          it.id == saved.id && it.statusUpdate.status == SubscriptionStatus.ACTIVATED
        }
        .verifyComplete()
    }

    @Test
    fun `should not find deactivated subscriptions for delivery`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val subscription = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.DEACTIVATED, "stopped", FIXED_TIME)
      )
      mongoTemplate.save(subscription).block()

      val consumerMessage = testConsumerMessage()

      StepVerifier.create(service.findSubscriptionsFor(consumerMessage))
        .verifyComplete()
    }

    @Test
    fun `should block subscription when callback fails`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val subscription = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!

      val blockResult = service.blockSubscription(saved.id!!, "Callback returned 500").block()!!
      assert(blockResult.status == SubscriptionStatus.BLOCKED) {
        "Expected BLOCKED but got ${blockResult.status}"
      }

      val blocked = subscriptionRepository.findById(saved.id!!).block()!!
      assert(blocked.statusUpdate.status == SubscriptionStatus.BLOCKED)
      assert(blocked.statusUpdate.reason == "Callback returned 500")
    }

    @Test
    fun `should save blocked subscription message for retry`() {
      val bsm = testBlockedSubscriptionMessage()

      StepVerifier.create(service.saveBlockedSubscriptionMessage(bsm))
        .expectNextMatches { it.spanId == bsm.spanId }
        .verifyComplete()
    }

    @Test
    fun `should find all blocked messages for a subscription`() {
      val subId = objectId()
      val dto = testSubscriptionDTO(subscriptionId = subId)
      val bsm1 = BlockedSubscriptionMessage(
        objectId(), testConsumerMessage(), dto, 3,
        StatusUpdate(SubscriptionStatus.BLOCKED, "fail1", FIXED_TIME)
      )
      val bsm2 = BlockedSubscriptionMessage(
        objectId(), testConsumerMessage(), dto, 3,
        StatusUpdate(SubscriptionStatus.BLOCKED, "fail2", FIXED_TIME)
      )
      mongoTemplate.save(bsm1).block()
      mongoTemplate.save(bsm2).block()

      StepVerifier.create(service.findAllBlockedMessagesForSubscription(subId).collectList())
        .expectNextMatches { it.size == 2 }
        .verifyComplete()
    }

    @Test
    fun `should delete blocked message after successful retry`() {
      val bsm = testBlockedSubscriptionMessage()
      val saved = mongoTemplate.save(bsm).block()!!

      StepVerifier.create(service.deleteBlockedMessage(saved))
        .expectNextMatches { it.id == saved.id }
        .verifyComplete()

      StepVerifier.create(
        mongoTemplate.findById(saved.id!!, BlockedSubscriptionMessage::class.java)
      )
        .verifyComplete()
    }

    @Test
    fun `should unblock subscription and transition back to activated`() {
      val subscription = Subscription(
        TEST_TOPIC, testApplicationDetails(), testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.BLOCKED, "callback failed", FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!

      StepVerifier.create(service.unblockSubscription(saved.id!!))
        .expectNext(SubscriptionStatus.ACTIVATED)
        .verifyComplete()

      val unblocked = subscriptionRepository.findById(saved.id!!).block()!!
      assert(unblocked.statusUpdate.status == SubscriptionStatus.ACTIVATED)
    }
  }

  @Nested
  @DisplayName("Retry Behavior")
  inner class RetryBehavior {

    @Test
    fun `should block subscription and accumulate blocked messages`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val subscription = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!
      val subDto = saved.dto()

      // Simulate 3 failed delivery attempts creating blocked messages
      for (i in 1..3) {
        val bsm = BlockedSubscriptionMessage(
          objectId(), testConsumerMessage(), subDto, i,
          StatusUpdate(SubscriptionStatus.BLOCKED, "Attempt $i failed", Instant.now())
        )
        mongoTemplate.save(bsm).block()
      }

      // Block the subscription after all retries exhausted
      service.blockSubscription(saved.id!!, "Max retries exceeded").block()

      // Verify subscription is blocked in the database
      val blockedSub = subscriptionRepository.findById(saved.id!!).block()!!
      assert(blockedSub.statusUpdate.status == SubscriptionStatus.BLOCKED)

      // Verify all 3 blocked messages are stored
      StepVerifier.create(service.findAllBlockedMessagesForSubscription(saved.id!!).collectList())
        .expectNextMatches { it.size == 3 }
        .verifyComplete()
    }

    @Test
    fun `should reactivate blocked subscription via unblock`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val subscription = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.BLOCKED, "failed", FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!

      // Unblock the subscription (triggers re-send of blocked messages)
      val status = service.unblockSubscription(saved.id!!).block()!!
      assert(status == SubscriptionStatus.ACTIVATED) {
        "Expected ACTIVATED but got $status"
      }

      // Verify subscription is activated in the database
      val unblocked = subscriptionRepository.findById(saved.id!!).block()!!
      assert(unblocked.statusUpdate.status == SubscriptionStatus.ACTIVATED)
    }

    @Test
    fun `should handle block-unblock-block cycle`() {
      val appDetails = testApplicationDetails(entity = TEST_ENTITY)
      val subscription = Subscription(
        TEST_TOPIC, appDetails, testCallbackDetails(),
        statusUpdate = StatusUpdate(SubscriptionStatus.ACTIVATED, null, FIXED_TIME)
      )
      val saved = mongoTemplate.save(subscription).block()!!

      // First block
      val firstBlock = service.blockSubscription(saved.id!!, "First failure").block()!!
      assert(firstBlock.status == SubscriptionStatus.BLOCKED)

      // Unblock
      val unblocked = service.unblockSubscription(saved.id!!).block()!!
      assert(unblocked == SubscriptionStatus.ACTIVATED)

      // Second block
      val secondBlock = service.blockSubscription(saved.id!!, "Second failure").block()!!
      assert(secondBlock.status == SubscriptionStatus.BLOCKED)

      val finalState = subscriptionRepository.findById(saved.id!!).block()!!
      assert(finalState.statusUpdate.status == SubscriptionStatus.BLOCKED)
      assert(finalState.statusUpdate.reason == "Second failure")
    }
  }

  @Nested
  @DisplayName("Create Subscription with Real MongoDB")
  inner class CreateSubscriptionIntegration {

    @Test
    fun `should create subscription persisted in MongoDB`() {
      val (app, callback) = seedApplicationAndCallback()

      // The service's createSubscription calls:
      //   callbackRepository.findById(callbackId)
      //   .zipWhen { applicationRepository.findByIdVerifyingReadAccess(it.applicationId) }
      // Without AOP, findByIdVerifyingReadAccess just calls findById on real DB.
      val createRequest = CreateSubscriptionRequest(TEST_TOPIC, callback.id!!)

      StepVerifier.create(service.createSubscription(createRequest))
        .expectNextMatches { sub ->
          sub.topic == TEST_TOPIC &&
          sub.statusUpdate.status == SubscriptionStatus.DRAFT &&
          sub.callback.callbackId == callback.id &&
          sub.application.name == "Lifecycle Test App"
        }
        .verifyComplete()
    }

    @Test
    fun `should return existing draft when creating duplicate subscription`() {
      val (app, callback) = seedApplicationAndCallback()
      val createRequest = CreateSubscriptionRequest(TEST_TOPIC, callback.id!!)

      // Create first subscription
      val first = service.createSubscription(createRequest).block()!!

      // Create duplicate - should return existing draft
      val second = service.createSubscription(createRequest).block()!!

      assert(first.id == second.id) {
        "Expected same subscription ID but got first=${first.id} second=${second.id}"
      }
    }
  }

  @Nested
  @DisplayName("Verify Subscription with Real MongoDB")
  inner class VerifySubscriptionIntegration {

    @Test
    fun `should verify subscription updating status to VALIDATED in database`() {
      val openApiDetails = WebhookApiDetails(requiresApproval = false, topics = listOf(TEST_TOPIC))
      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))
      whenever(subscriptionVerifier.verify(any(), any()))
        .thenReturn(Mono.just(ResponseEntity.ok().body("ok".toByteArray())))

      val (app, callback) = seedApplicationAndCallback()
      val createRequest = CreateSubscriptionRequest(TEST_TOPIC, callback.id!!)
      val created = service.createSubscription(createRequest).block()!!

      // Verify
      val verifyRequest = VerifySubscriptionRequest("test-payload", emptyMap())
      val response = service.verifySubscription(created.id!!, verifyRequest).block()!!
      assert(response.statusCodeValue == 200)

      // Confirm status persisted as VALIDATED
      val afterVerify = subscriptionRepository.findById(created.id!!).block()!!
      assert(afterVerify.statusUpdate.status == SubscriptionStatus.VALIDATED) {
        "Expected VALIDATED but got ${afterVerify.statusUpdate.status}"
      }
    }
  }

  @Nested
  @DisplayName("Full Create-Verify-Activate Lifecycle")
  inner class FullLifecycle {

    @Test
    fun `should complete full create-verify-activate-deactivate cycle in database`() {
      val openApiDetails = WebhookApiDetails(requiresApproval = false, topics = listOf(TEST_TOPIC))
      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))
      whenever(subscriptionVerifier.verify(any(), any()))
        .thenReturn(Mono.just(ResponseEntity.ok().body("ok".toByteArray())))

      val (app, callback) = seedApplicationAndCallback()

      // Step 1: Create
      val created = service.createSubscription(CreateSubscriptionRequest(TEST_TOPIC, callback.id!!)).block()!!
      assert(created.statusUpdate.status == SubscriptionStatus.DRAFT)

      // Step 2: Verify
      service.verifySubscription(created.id!!, VerifySubscriptionRequest("body", emptyMap())).block()
      val afterVerify = subscriptionRepository.findById(created.id!!).block()!!
      assert(afterVerify.statusUpdate.status == SubscriptionStatus.VALIDATED)

      // Step 3: Activate
      val activatedStatus = service.activateSubscription(created.id!!).block()!!
      assert(activatedStatus == SubscriptionStatus.ACTIVATED)
      val afterActivate = subscriptionRepository.findById(created.id!!).block()!!
      assert(afterActivate.statusUpdate.status == SubscriptionStatus.ACTIVATED)

      // Step 4: Deactivate
      val deactivatedStatus = service.deactivateSubscription(created.id!!, ReasonRequest("done")).block()!!
      assert(deactivatedStatus == SubscriptionStatus.DEACTIVATED)
      val afterDeactivate = subscriptionRepository.findById(created.id!!).block()!!
      assert(afterDeactivate.statusUpdate.status == SubscriptionStatus.DEACTIVATED)
    }

    @Test
    fun `should handle delivery failure with block and recovery via unblock`() {
      val openApiDetails = WebhookApiDetails(requiresApproval = false, topics = listOf(TEST_TOPIC))
      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))
      whenever(subscriptionVerifier.verify(any(), any()))
        .thenReturn(Mono.just(ResponseEntity.ok().body("ok".toByteArray())))

      val (app, callback) = seedApplicationAndCallback()

      // Create and activate
      val created = service.createSubscription(CreateSubscriptionRequest(TEST_TOPIC, callback.id!!)).block()!!
      service.verifySubscription(created.id!!, VerifySubscriptionRequest("body", emptyMap())).block()
      service.activateSubscription(created.id!!).block()

      // Simulate failed callback delivery -> block
      val blocked = service.blockSubscription(created.id!!, "callback timeout after 3 retries").block()!!
      assert(blocked.status == SubscriptionStatus.BLOCKED)

      // Save blocked message representing failed delivery
      val subDto = subscriptionRepository.findById(created.id!!).block()!!.dto()
      val bsm = BlockedSubscriptionMessage(
        objectId(), testConsumerMessage(), subDto, 3,
        StatusUpdate(SubscriptionStatus.BLOCKED, "callback timeout", Instant.now())
      )
      mongoTemplate.save(bsm).block()

      // Verify blocked message is retrievable
      val blockedMessages = service.findAllBlockedMessagesForSubscription(created.id!!).collectList().block()!!
      assert(blockedMessages.size == 1)

      // Recovery: unblock subscription
      val unblocked = service.unblockSubscription(created.id!!).block()!!
      assert(unblocked == SubscriptionStatus.ACTIVATED)

      val finalState = subscriptionRepository.findById(created.id!!).block()!!
      assert(finalState.statusUpdate.status == SubscriptionStatus.ACTIVATED)
    }
  }
}
