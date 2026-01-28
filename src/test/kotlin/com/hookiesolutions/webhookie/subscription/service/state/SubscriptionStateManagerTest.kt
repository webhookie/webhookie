package com.hookiesolutions.webhookie.subscription.service.state

import com.hookiesolutions.webhookie.common.model.dto.SubscriptionStatus
import com.hookiesolutions.webhookie.common.model.dto.WebhookApiDetails
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_TOPIC
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testSubscription
import com.hookiesolutions.webhookie.webhook.service.WebhookApiServiceDelegate
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.whenever
import org.springframework.security.access.AccessDeniedException
import reactor.core.publisher.Mono
import reactor.test.StepVerifier

@ExtendWith(MockitoExtension::class)
@DisplayName("SubscriptionStateManager")
class SubscriptionStateManagerTest {

  private lateinit var stateManager: SubscriptionStateManager

  @Mock
  private lateinit var webhookServiceDelegate: WebhookApiServiceDelegate

  private lateinit var openStateManager: OpenWebhookSubscriptionStateManager
  private lateinit var closedStateManager: ClosedWebhookSubscriptionStateManager

  @BeforeEach
  fun setUp() {
    openStateManager = OpenWebhookSubscriptionStateManager()
    closedStateManager = ClosedWebhookSubscriptionStateManager()
    stateManager = SubscriptionStateManager(webhookServiceDelegate, openStateManager, closedStateManager)
  }

  @Nested
  @DisplayName("canBeDeleted")
  inner class CanBeDeleted {

    @Test
    fun `should allow deletion of DRAFT subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      StepVerifier.create(stateManager.canBeDeleted(subscription))
        .expectNext(subscription)
        .verifyComplete()
    }

    @Test
    fun `should allow deletion of DEACTIVATED subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.DEACTIVATED)

      StepVerifier.create(stateManager.canBeDeleted(subscription))
        .expectNext(subscription)
        .verifyComplete()
    }

    @Test
    fun `should allow deletion of VALIDATED subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.VALIDATED)

      StepVerifier.create(stateManager.canBeDeleted(subscription))
        .expectNext(subscription)
        .verifyComplete()
    }

    @Test
    fun `should reject deletion of ACTIVATED subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.ACTIVATED)

      StepVerifier.create(stateManager.canBeDeleted(subscription))
        .expectError(AccessDeniedException::class.java)
        .verify()
    }
  }

  @Nested
  @DisplayName("canBeUpdated")
  inner class CanBeUpdated {

    @Test
    fun `should allow update of DRAFT subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      StepVerifier.create(stateManager.canBeUpdated(subscription))
        .expectNext(subscription)
        .verifyComplete()
    }

    @Test
    fun `should allow update of VALIDATED subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.VALIDATED)

      StepVerifier.create(stateManager.canBeUpdated(subscription))
        .expectNext(subscription)
        .verifyComplete()
    }

    @Test
    fun `should allow update of READY_TO_SUBMIT subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.READY_TO_SUBMIT)

      StepVerifier.create(stateManager.canBeUpdated(subscription))
        .expectNext(subscription)
        .verifyComplete()
    }

    @Test
    fun `should reject update of ACTIVATED subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.ACTIVATED)

      StepVerifier.create(stateManager.canBeUpdated(subscription))
        .expectError(AccessDeniedException::class.java)
        .verify()
    }

    @Test
    fun `should reject update of SUBMITTED subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.SUBMITTED)

      StepVerifier.create(stateManager.canBeUpdated(subscription))
        .expectError(AccessDeniedException::class.java)
        .verify()
    }

    @Test
    fun `should reject update of BLOCKED subscription`() {
      val subscription = testSubscription(status = SubscriptionStatus.BLOCKED)

      StepVerifier.create(stateManager.canBeUpdated(subscription))
        .expectError(AccessDeniedException::class.java)
        .verify()
    }
  }

  @Nested
  @DisplayName("Open Webhook State Transitions")
  inner class OpenWebhookTransitions {

    private val openApiDetails = WebhookApiDetails(requiresApproval = false, topics = listOf(TEST_TOPIC))

    @Test
    fun `DRAFT can be verified to VALIDATED`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))

      StepVerifier.create(stateManager.canBeVerified(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.VALIDATED &&
          it.validStatusList.contains(SubscriptionStatus.DRAFT)
        }
        .verifyComplete()
    }

    @Test
    fun `VALIDATED can be verified again (re-validation)`() {
      val subscription = testSubscription(status = SubscriptionStatus.VALIDATED)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))

      StepVerifier.create(stateManager.canBeVerified(subscription))
        .expectNextMatches { it.toBe == SubscriptionStatus.VALIDATED }
        .verifyComplete()
    }

    @Test
    fun `VALIDATED can be activated`() {
      val subscription = testSubscription(status = SubscriptionStatus.VALIDATED)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))

      StepVerifier.create(stateManager.canBeActivated(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.ACTIVATED &&
          it.validStatusList.contains(SubscriptionStatus.VALIDATED)
        }
        .verifyComplete()
    }

    @Test
    fun `DEACTIVATED can be activated`() {
      val subscription = testSubscription(status = SubscriptionStatus.DEACTIVATED)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))

      StepVerifier.create(stateManager.canBeActivated(subscription))
        .expectNextMatches { it.toBe == SubscriptionStatus.ACTIVATED }
        .verifyComplete()
    }

    @Test
    fun `DRAFT cannot be activated directly`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(openApiDetails))

      StepVerifier.create(stateManager.canBeActivated(subscription))
        .expectError(IllegalArgumentException::class.java)
        .verify()
    }

    @Test
    fun `ACTIVATED can be deactivated`() {
      val subscription = testSubscription(status = SubscriptionStatus.ACTIVATED)

      StepVerifier.create(stateManager.canBeDeactivated(subscription))
        .expectNextMatches { it.toBe == SubscriptionStatus.DEACTIVATED }
        .verifyComplete()
    }

    @Test
    fun `SUSPENDED can be deactivated`() {
      val subscription = testSubscription(status = SubscriptionStatus.SUSPENDED)

      StepVerifier.create(stateManager.canBeDeactivated(subscription))
        .expectNextMatches { it.toBe == SubscriptionStatus.DEACTIVATED }
        .verifyComplete()
    }

    @Test
    fun `DRAFT cannot be deactivated`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      StepVerifier.create(stateManager.canBeDeactivated(subscription))
        .expectError(IllegalArgumentException::class.java)
        .verify()
    }
  }

  @Nested
  @DisplayName("Closed Webhook State Transitions (requires approval)")
  inner class ClosedWebhookTransitions {

    private val closedApiDetails = WebhookApiDetails(requiresApproval = true, topics = listOf(TEST_TOPIC))

    @Test
    fun `DRAFT can be verified to READY_TO_SUBMIT`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(closedApiDetails))

      StepVerifier.create(stateManager.canBeVerified(subscription))
        .expectNextMatches { it.toBe == SubscriptionStatus.READY_TO_SUBMIT }
        .verifyComplete()
    }

    @Test
    fun `READY_TO_SUBMIT can be submitted`() {
      val subscription = testSubscription(status = SubscriptionStatus.READY_TO_SUBMIT)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(closedApiDetails))

      StepVerifier.create(stateManager.canBeSubmitted(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.SUBMITTED &&
          it.validStatusList.contains(SubscriptionStatus.READY_TO_SUBMIT)
        }
        .verifyComplete()
    }

    @Test
    fun `SUBMITTED can be approved`() {
      val subscription = testSubscription(status = SubscriptionStatus.SUBMITTED)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(closedApiDetails))

      StepVerifier.create(stateManager.canBeApproved(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.APPROVED &&
          it.validStatusList.contains(SubscriptionStatus.SUBMITTED)
        }
        .verifyComplete()
    }

    @Test
    fun `SUBMITTED can be rejected`() {
      val subscription = testSubscription(status = SubscriptionStatus.SUBMITTED)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(closedApiDetails))

      StepVerifier.create(stateManager.canBeRejected(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.REJECTED &&
          it.validStatusList.contains(SubscriptionStatus.SUBMITTED)
        }
        .verifyComplete()
    }

    @Test
    fun `APPROVED can be activated`() {
      val subscription = testSubscription(status = SubscriptionStatus.APPROVED)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(closedApiDetails))

      StepVerifier.create(stateManager.canBeActivated(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.ACTIVATED &&
          it.validStatusList.contains(SubscriptionStatus.APPROVED)
        }
        .verifyComplete()
    }

    @Test
    fun `VALIDATED cannot be activated in closed webhook (requires approval)`() {
      val subscription = testSubscription(status = SubscriptionStatus.VALIDATED)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(closedApiDetails))

      StepVerifier.create(stateManager.canBeActivated(subscription))
        .expectError(IllegalArgumentException::class.java)
        .verify()
    }

    @Test
    fun `DRAFT cannot be submitted directly`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      whenever(webhookServiceDelegate.webhookApiDetailsByTopic(TEST_TOPIC))
        .thenReturn(Mono.just(closedApiDetails))

      StepVerifier.create(stateManager.canBeSubmitted(subscription))
        .expectError(IllegalArgumentException::class.java)
        .verify()
    }
  }

  @Nested
  @DisplayName("Suspend and Unsuspend")
  inner class SuspendUnsuspend {

    @Test
    fun `ACTIVATED can be suspended`() {
      val subscription = testSubscription(status = SubscriptionStatus.ACTIVATED)

      StepVerifier.create(stateManager.canBeSuspended(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.SUSPENDED &&
          it.validStatusList.contains(SubscriptionStatus.ACTIVATED)
        }
        .verifyComplete()
    }

    @Test
    fun `BLOCKED can be suspended`() {
      val subscription = testSubscription(status = SubscriptionStatus.BLOCKED)

      StepVerifier.create(stateManager.canBeSuspended(subscription))
        .expectNextMatches { it.toBe == SubscriptionStatus.SUSPENDED }
        .verifyComplete()
    }

    @Test
    fun `SUSPENDED can be unsuspended to DEACTIVATED`() {
      val subscription = testSubscription(status = SubscriptionStatus.SUSPENDED)

      StepVerifier.create(stateManager.canBeUnsuspended(subscription))
        .expectNextMatches {
          it.toBe == SubscriptionStatus.DEACTIVATED &&
          it.validStatusList.contains(SubscriptionStatus.SUSPENDED)
        }
        .verifyComplete()
    }

    @Test
    fun `DRAFT cannot be suspended`() {
      val subscription = testSubscription(status = SubscriptionStatus.DRAFT)

      StepVerifier.create(stateManager.canBeSuspended(subscription))
        .expectError(IllegalArgumentException::class.java)
        .verify()
    }
  }
}
