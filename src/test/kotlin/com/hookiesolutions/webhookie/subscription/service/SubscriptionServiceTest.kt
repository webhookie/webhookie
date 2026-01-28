package com.hookiesolutions.webhookie.subscription.service

import com.hookiesolutions.webhookie.common.message.ConsumerMessage
import com.hookiesolutions.webhookie.common.model.dto.StatusUpdate
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionStatus
import com.hookiesolutions.webhookie.common.service.TimeMachine
import com.hookiesolutions.webhookie.security.service.SecurityHandler
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.FIXED_TIME
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_ENTITY
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_TOPIC
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_USER_EMAIL
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.objectId
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testApplication
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testBlockedSubscriptionMessage
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testCallback
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testConsumerMessage
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testSubscription
import com.hookiesolutions.webhookie.subscription.domain.ApplicationRepository
import com.hookiesolutions.webhookie.subscription.domain.BlockedSubscriptionMessageRepository
import com.hookiesolutions.webhookie.subscription.domain.Subscription
import com.hookiesolutions.webhookie.subscription.domain.SubscriptionRepository
import com.hookiesolutions.webhookie.subscription.domain.callback.CallbackRepository
import com.hookiesolutions.webhookie.subscription.service.factory.ConversionsFactory
import com.hookiesolutions.webhookie.subscription.service.model.subscription.CreateSubscriptionRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.ReasonRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.VerifySubscriptionRequest
import com.hookiesolutions.webhookie.subscription.service.state.SubscriptionStateManager
import com.hookiesolutions.webhookie.subscription.service.state.SubscriptionStatusUpdate
import com.hookiesolutions.webhookie.subscription.service.verifier.SubscriptionVerifier
import com.hookiesolutions.webhookie.webhook.service.WebhookApiServiceDelegate
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.messaging.MessageChannel
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.test.StepVerifier

@ExtendWith(MockitoExtension::class)
@DisplayName("SubscriptionService")
class SubscriptionServiceTest {

  private lateinit var service: SubscriptionService

  @Mock private lateinit var securityHandler: SecurityHandler
  @Mock private lateinit var timeMachine: TimeMachine
  @Mock private lateinit var signor: SubscriptionSignor
  @Mock private lateinit var factory: ConversionsFactory
  @Mock private lateinit var repository: SubscriptionRepository
  @Mock private lateinit var bsmRepository: BlockedSubscriptionMessageRepository
  @Mock private lateinit var callbackRepository: CallbackRepository
  @Mock private lateinit var applicationRepository: ApplicationRepository
  @Mock private lateinit var stateManager: SubscriptionStateManager
  @Mock private lateinit var subscriptionVerifier: SubscriptionVerifier
  @Mock private lateinit var unblockedSubscriptionChannel: MessageChannel
  @Mock private lateinit var subscriptionActivatedChannel: MessageChannel
  @Mock private lateinit var subscriptionDeactivatedChannel: MessageChannel
  @Mock private lateinit var webhookServiceDelegate: WebhookApiServiceDelegate

  private val log = LoggerFactory.getLogger(SubscriptionService::class.java)

  @BeforeEach
  fun setUp() {
    service = SubscriptionService(
      log,
      securityHandler,
      timeMachine,
      signor,
      factory,
      repository,
      bsmRepository,
      callbackRepository,
      applicationRepository,
      stateManager,
      subscriptionVerifier,
      unblockedSubscriptionChannel,
      subscriptionActivatedChannel,
      subscriptionDeactivatedChannel,
      webhookServiceDelegate
    )
  }

  @Nested
  @DisplayName("createSubscription")
  inner class CreateSubscription {

    @Test
    fun `should create subscription when callback and application exist`() {
      val callbackId = objectId()
      val appId = objectId()
      val request = CreateSubscriptionRequest(TEST_TOPIC, callbackId)
      val callback = testCallback(id = callbackId, applicationId = appId)
      val application = testApplication(id = appId)
      val subscription = testSubscription()

      whenever(callbackRepository.findById(callbackId)).thenReturn(Mono.just(callback))
      whenever(applicationRepository.findByIdVerifyingReadAccess(appId)).thenReturn(Mono.just(application))
      whenever(factory.createSubscription(application, callback, request)).thenReturn(subscription)
      whenever(repository.findDraftSubscription(subscription.topic, subscription.callback.callbackId))
        .thenReturn(Mono.empty())
      whenever(repository.save(subscription)).thenReturn(Mono.just(subscription))

      StepVerifier.create(service.createSubscription(request))
        .expectNextMatches { it.topic == TEST_TOPIC }
        .verifyComplete()

      verify(callbackRepository).findById(callbackId)
      verify(applicationRepository).findByIdVerifyingReadAccess(appId)
    }

    @Test
    fun `should return existing draft when duplicate subscription exists`() {
      val callbackId = objectId()
      val appId = objectId()
      val request = CreateSubscriptionRequest(TEST_TOPIC, callbackId)
      val callback = testCallback(id = callbackId, applicationId = appId)
      val application = testApplication(id = appId)
      val subscription = testSubscription()
      val existingDraft = testSubscription(id = objectId())

      whenever(callbackRepository.findById(callbackId)).thenReturn(Mono.just(callback))
      whenever(applicationRepository.findByIdVerifyingReadAccess(appId)).thenReturn(Mono.just(application))
      whenever(factory.createSubscription(application, callback, request)).thenReturn(subscription)
      whenever(repository.findDraftSubscription(subscription.topic, subscription.callback.callbackId))
        .thenReturn(Mono.just(existingDraft))

      StepVerifier.create(service.createSubscription(request))
        .expectNextMatches { it.id == existingDraft.id }
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("deleteSubscription")
  inner class DeleteSubscription {

    @Test
    fun `should delete subscription when not activated`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.DRAFT)

      whenever(repository.findByIdVerifyingWriteAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeDeleted(subscription)).thenReturn(Mono.just(subscription))
      whenever(repository.delete(any<com.hookiesolutions.webhookie.common.model.DeletableEntity<Subscription>>()))
        .thenReturn(Mono.just(subId))
      whenever(bsmRepository.deleteSubscriptionMessages(subId)).thenReturn(Mono.just(0L))

      StepVerifier.create(service.deleteSubscription(subId))
        .expectNext("0")
        .verifyComplete()
    }

    @Test
    fun `should reject deletion of activated subscription`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.ACTIVATED)

      whenever(repository.findByIdVerifyingWriteAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeDeleted(subscription))
        .thenReturn(Mono.error(org.springframework.security.access.AccessDeniedException("ACTIVATED subscription cannot be deleted!")))

      StepVerifier.create(service.deleteSubscription(subId))
        .expectError(org.springframework.security.access.AccessDeniedException::class.java)
        .verify()
    }
  }

  @Nested
  @DisplayName("verifySubscription")
  inner class VerifySubscription {

    @Test
    fun `should verify subscription and update status`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.DRAFT)
      val request = VerifySubscriptionRequest("test-payload", mapOf("X-Test" to "value"))
      val statusUpdate = SubscriptionStatusUpdate(
        subscription,
        listOf(SubscriptionStatus.DRAFT, SubscriptionStatus.VALIDATED),
        SubscriptionStatus.VALIDATED
      )
      val responseEntity = ResponseEntity.ok().body("ok".toByteArray())
      val updatedSubscription = testSubscription(id = subId, status = SubscriptionStatus.VALIDATED)

      whenever(repository.findByIdVerifyingWriteAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeVerified(subscription)).thenReturn(Mono.just(statusUpdate))
      whenever(subscriptionVerifier.verify(subscription, request)).thenReturn(Mono.just(responseEntity))
      whenever(timeMachine.now()).thenReturn(FIXED_TIME)
      whenever(repository.statusUpdate(eq(subId), any(), any())).thenReturn(Mono.just(updatedSubscription))

      StepVerifier.create(service.verifySubscription(subId, request))
        .expectNextMatches { it.statusCodeValue == 200 }
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("activateSubscription")
  inner class ActivateSubscription {

    @Test
    fun `should activate validated subscription`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.VALIDATED)
      val statusUpdate = SubscriptionStatusUpdate(
        subscription,
        listOf(SubscriptionStatus.VALIDATED, SubscriptionStatus.DEACTIVATED),
        SubscriptionStatus.ACTIVATED
      )
      val activatedSubscription = testSubscription(id = subId, status = SubscriptionStatus.ACTIVATED)

      whenever(repository.findByIdVerifyingWriteAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeActivated(subscription)).thenReturn(Mono.just(statusUpdate))
      whenever(timeMachine.now()).thenReturn(FIXED_TIME)
      whenever(repository.statusUpdate(eq(subId), any(), any())).thenReturn(Mono.just(activatedSubscription))
      whenever(callbackRepository.lockCallback(activatedSubscription.callback.callbackId))
        .thenReturn(Mono.just(activatedSubscription.callback.callbackId))
      whenever(subscriptionActivatedChannel.send(any())).thenReturn(true)

      StepVerifier.create(service.activateSubscription(subId))
        .expectNext(SubscriptionStatus.ACTIVATED)
        .verifyComplete()
    }

    @Test
    fun `should reject activation of draft subscription`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.DRAFT)

      whenever(repository.findByIdVerifyingWriteAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeActivated(subscription))
        .thenReturn(Mono.error(IllegalArgumentException("Draft Subscription cannot be Activated")))

      StepVerifier.create(service.activateSubscription(subId))
        .expectError(IllegalArgumentException::class.java)
        .verify()
    }
  }

  @Nested
  @DisplayName("deactivateSubscription")
  inner class DeactivateSubscription {

    @Test
    fun `should deactivate activated subscription`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.ACTIVATED)
      val statusUpdate = SubscriptionStatusUpdate(
        subscription,
        listOf(SubscriptionStatus.ACTIVATED, SubscriptionStatus.SUSPENDED),
        SubscriptionStatus.DEACTIVATED
      )
      val deactivatedSub = testSubscription(id = subId, status = SubscriptionStatus.DEACTIVATED)
      val request = ReasonRequest("No longer needed")

      whenever(repository.findByIdVerifyingWriteAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeDeactivated(subscription)).thenReturn(Mono.just(statusUpdate))
      whenever(timeMachine.now()).thenReturn(FIXED_TIME)
      whenever(repository.statusUpdate(eq(subId), any(), any())).thenReturn(Mono.just(deactivatedSub))
      whenever(subscriptionDeactivatedChannel.send(any())).thenReturn(true)

      StepVerifier.create(service.deactivateSubscription(subId, request))
        .expectNext(SubscriptionStatus.DEACTIVATED)
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("blockSubscription")
  inner class BlockSubscription {

    @Test
    fun `should block subscription with reason`() {
      val subId = objectId()
      val reason = "Callback not responding"
      val blockedSub = testSubscription(id = subId, status = SubscriptionStatus.BLOCKED)

      whenever(timeMachine.now()).thenReturn(FIXED_TIME)
      whenever(repository.statusUpdate(eq(subId), any(), any())).thenReturn(Mono.just(blockedSub))

      StepVerifier.create(service.blockSubscription(subId, reason))
        .expectNextMatches { it.status == SubscriptionStatus.BLOCKED }
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("unblockSubscription")
  inner class UnblockSubscription {

    @Test
    fun `should unblock subscription and send to channel`() {
      val subId = objectId()
      val activatedSub = testSubscription(id = subId, status = SubscriptionStatus.ACTIVATED)

      whenever(timeMachine.now()).thenReturn(FIXED_TIME)
      whenever(repository.statusUpdate(eq(subId), any(), any())).thenReturn(Mono.just(activatedSub))
      whenever(unblockedSubscriptionChannel.send(any())).thenReturn(true)

      StepVerifier.create(service.unblockSubscription(subId))
        .expectNext(SubscriptionStatus.ACTIVATED)
        .verifyComplete()

      verify(unblockedSubscriptionChannel).send(any())
    }
  }

  @Nested
  @DisplayName("findSubscriptionsFor")
  inner class FindSubscriptionsFor {

    @Test
    fun `should find subscriptions for consumer message`() {
      val sub1 = testSubscription(status = SubscriptionStatus.ACTIVATED)
      val sub2 = testSubscription(status = SubscriptionStatus.ACTIVATED)
      val message = testConsumerMessage()

      whenever(repository.findAuthorizedTopicSubscriptions(message.topic, message.authorizedSubscribers))
        .thenReturn(Flux.just(sub1, sub2))

      StepVerifier.create(service.findSubscriptionsFor(message))
        .expectNext(sub1)
        .expectNext(sub2)
        .verifyComplete()
    }

    @Test
    fun `should return empty when no subscriptions match`() {
      val message = testConsumerMessage(topic = "unknown.topic")

      whenever(repository.findAuthorizedTopicSubscriptions(message.topic, message.authorizedSubscribers))
        .thenReturn(Flux.empty())

      StepVerifier.create(service.findSubscriptionsFor(message))
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("saveBlockedSubscriptionMessage")
  inner class SaveBlockedSubscriptionMessage {

    @Test
    fun `should save blocked subscription message`() {
      val bsm = testBlockedSubscriptionMessage()

      whenever(repository.saveBlockedSubscriptionMessage(bsm)).thenReturn(Mono.just(bsm))

      StepVerifier.create(service.saveBlockedSubscriptionMessage(bsm))
        .expectNext(bsm)
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("findAllBlockedMessagesForSubscription")
  inner class FindAllBlockedMessages {

    @Test
    fun `should return blocked messages for subscription`() {
      val subId = objectId()
      val bsm = testBlockedSubscriptionMessage()

      whenever(repository.findAllBlockedMessagesForSubscription(subId))
        .thenReturn(Flux.just(bsm))

      StepVerifier.create(service.findAllBlockedMessagesForSubscription(subId))
        .expectNext(bsm)
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("subscriptionById")
  inner class SubscriptionById {

    @Test
    fun `should return subscription by id`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId)

      whenever(repository.findById(subId)).thenReturn(Mono.just(subscription))

      StepVerifier.create(service.subscriptionById(subId))
        .expectNext(subscription)
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("suspendSubscription")
  inner class SuspendSubscription {

    @Test
    fun `should suspend activated subscription`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.ACTIVATED)
      val statusUpdate = SubscriptionStatusUpdate(
        subscription,
        listOf(SubscriptionStatus.ACTIVATED, SubscriptionStatus.DEACTIVATED, SubscriptionStatus.APPROVED,
          SubscriptionStatus.VALIDATED, SubscriptionStatus.BLOCKED),
        SubscriptionStatus.SUSPENDED
      )
      val suspendedSub = testSubscription(id = subId, status = SubscriptionStatus.SUSPENDED)
      val request = ReasonRequest("Webhook API removed")

      whenever(repository.findByIdVerifyingProviderAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeSuspended(subscription)).thenReturn(Mono.just(statusUpdate))
      whenever(timeMachine.now()).thenReturn(FIXED_TIME)
      whenever(repository.statusUpdate(eq(subId), any(), any())).thenReturn(Mono.just(suspendedSub))
      whenever(subscriptionDeactivatedChannel.send(any())).thenReturn(true)

      StepVerifier.create(service.suspendSubscription(subId, request))
        .expectNext(SubscriptionStatus.SUSPENDED)
        .verifyComplete()
    }
  }

  @Nested
  @DisplayName("unsuspendSubscription")
  inner class UnsuspendSubscription {

    @Test
    fun `should unsuspend suspended subscription`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId, status = SubscriptionStatus.SUSPENDED)
      val statusUpdate = SubscriptionStatusUpdate(
        subscription,
        listOf(SubscriptionStatus.ACTIVATED, SubscriptionStatus.SUSPENDED),
        SubscriptionStatus.DEACTIVATED
      )
      val deactivatedSub = testSubscription(id = subId, status = SubscriptionStatus.DEACTIVATED)
      val request = ReasonRequest("Re-enabled")

      whenever(repository.findByIdVerifyingProviderAccess(subId)).thenReturn(Mono.just(subscription))
      whenever(stateManager.canBeUnsuspended(subscription)).thenReturn(Mono.just(statusUpdate))
      whenever(timeMachine.now()).thenReturn(FIXED_TIME)
      whenever(repository.statusUpdate(eq(subId), any(), any())).thenReturn(Mono.just(deactivatedSub))

      StepVerifier.create(service.unsuspendSubscription(subId, request))
        .expectNext(SubscriptionStatus.DEACTIVATED)
        .verifyComplete()
    }
  }
}
