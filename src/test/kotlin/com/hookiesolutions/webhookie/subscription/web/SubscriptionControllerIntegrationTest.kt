package com.hookiesolutions.webhookie.subscription.web

import com.hookiesolutions.webhookie.common.model.dto.StatusUpdate
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionStatus
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.FIXED_TIME
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.TEST_TOPIC
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.objectId
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testSubscription
import com.hookiesolutions.webhookie.subscription.service.SubscriptionService
import com.hookiesolutions.webhookie.subscription.service.model.subscription.CreateSubscriptionRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.ReasonRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.VerifySubscriptionRequest
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest
import org.springframework.boot.test.mock.bean.MockBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity
import org.springframework.security.config.web.server.ServerHttpSecurity
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.csrf
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockUser
import org.springframework.security.web.server.SecurityWebFilterChain
import org.springframework.test.web.reactive.server.WebTestClient
import reactor.core.publisher.Mono

@WebFluxTest(controllers = [SubscriptionController::class])
@Import(SubscriptionControllerIntegrationTest.TestSecurityConfig::class)
@DisplayName("SubscriptionController Integration Tests")
class SubscriptionControllerIntegrationTest {

  @Configuration
  @EnableWebFluxSecurity
  class TestSecurityConfig {
    @Bean
    fun securityWebFilterChain(http: ServerHttpSecurity): SecurityWebFilterChain {
      return http
        .csrf().disable()
        .authorizeExchange().anyExchange().permitAll()
        .and()
        .build()
    }

    @Bean
    fun log() = LoggerFactory.getLogger(SubscriptionController::class.java)
  }

  @Autowired
  private lateinit var webTestClient: WebTestClient

  @MockBean
  private lateinit var subscriptionService: SubscriptionService

  @Nested
  @DisplayName("POST /subscriptions - Create Subscription")
  inner class CreateSubscription {

    @Test
    fun `should create subscription and return 201`() {
      val callbackId = objectId()
      val subscription = testSubscription(topic = TEST_TOPIC)

      whenever(subscriptionService.createSubscription(any()))
        .thenReturn(Mono.just(subscription))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CreateSubscriptionRequest(TEST_TOPIC, callbackId))
        .exchange()
        .expectStatus().isCreated
        .expectBody()
        .jsonPath("$.topic").isEqualTo(TEST_TOPIC)
        .jsonPath("$.statusUpdate.status").isEqualTo("DRAFT")
    }

    @Test
    fun `should return subscription DTO with all fields`() {
      val subscription = testSubscription()

      whenever(subscriptionService.createSubscription(any()))
        .thenReturn(Mono.just(subscription))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CreateSubscriptionRequest(TEST_TOPIC, objectId()))
        .exchange()
        .expectStatus().isCreated
        .expectBody()
        .jsonPath("$.id").isNotEmpty
        .jsonPath("$.topic").isNotEmpty
        .jsonPath("$.application").isNotEmpty
        .jsonPath("$.callback").isNotEmpty
        .jsonPath("$.statusUpdate").isNotEmpty
    }
  }

  @Nested
  @DisplayName("GET /subscriptions/{id} - Get Subscription")
  inner class GetSubscription {

    @Test
    fun `should return subscription by id`() {
      val subId = objectId()
      val subscription = testSubscription(id = subId)

      whenever(subscriptionService.subscriptionByIdVerifyingReadAccess(subId))
        .thenReturn(Mono.just(subscription))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .get()
        .uri("/subscriptions/$subId")
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.id").isEqualTo(subId)
    }
  }

  @Nested
  @DisplayName("POST /subscriptions/{id}/verify - Verify Subscription")
  inner class VerifySubscription {

    @Test
    fun `should verify subscription callback and return 200`() {
      val subId = objectId()
      val responseBody = """{"status":"ok"}""".toByteArray()
      val responseEntity = ResponseEntity.ok().body(responseBody)

      whenever(subscriptionService.verifySubscription(eq(subId), any()))
        .thenReturn(Mono.just(responseEntity))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/verify")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(VerifySubscriptionRequest("test-payload", mapOf("X-Test" to "value")))
        .exchange()
        .expectStatus().isOk
    }
  }

  @Nested
  @DisplayName("POST /subscriptions/{id}/activate - Activate Subscription")
  inner class ActivateSubscription {

    @Test
    fun `should activate subscription and return status name`() {
      val subId = objectId()

      whenever(subscriptionService.activateSubscription(subId))
        .thenReturn(Mono.just(SubscriptionStatus.ACTIVATED))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/activate")
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("ACTIVATED")
    }
  }

  @Nested
  @DisplayName("POST /subscriptions/{id}/deactivate - Deactivate Subscription")
  inner class DeactivateSubscription {

    @Test
    fun `should deactivate subscription`() {
      val subId = objectId()

      whenever(subscriptionService.deactivateSubscription(eq(subId), any()))
        .thenReturn(Mono.just(SubscriptionStatus.DEACTIVATED))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/deactivate")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(ReasonRequest("No longer needed"))
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("DEACTIVATED")
    }
  }

  @Nested
  @DisplayName("POST /subscriptions/{id}/suspend - Suspend Subscription")
  inner class SuspendSubscription {

    @Test
    fun `should suspend subscription`() {
      val subId = objectId()

      whenever(subscriptionService.suspendSubscription(eq(subId), any()))
        .thenReturn(Mono.just(SubscriptionStatus.SUSPENDED))

      webTestClient
        .mutateWith(mockUser("provider@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_PROVIDER")))
        .post()
        .uri("/subscriptions/$subId/suspend")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(ReasonRequest("Maintenance"))
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("SUSPENDED")
    }
  }

  @Nested
  @DisplayName("POST /subscriptions/{id}/unblock - Unblock Subscription")
  inner class UnblockSubscription {

    @Test
    fun `should unblock subscription and return activated status`() {
      val subId = objectId()

      whenever(subscriptionService.unblockSubscription(subId))
        .thenReturn(Mono.just(SubscriptionStatus.ACTIVATED))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/unblock")
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("ACTIVATED")
    }
  }

  @Nested
  @DisplayName("PATCH /subscriptions/{id}/block - Block Subscription")
  inner class BlockSubscription {

    @Test
    fun `should block subscription`() {
      val subId = objectId()

      whenever(subscriptionService.blockSubscription(eq(subId), any()))
        .thenReturn(Mono.just(StatusUpdate(SubscriptionStatus.BLOCKED, "Blocked by user!", FIXED_TIME)))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .patch()
        .uri("/subscriptions/$subId/block")
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("BLOCKED")
    }
  }

  @Nested
  @DisplayName("DELETE /subscriptions/{id} - Delete Subscription")
  inner class DeleteSubscription {

    @Test
    fun `should delete subscription`() {
      val subId = objectId()

      whenever(subscriptionService.deleteSubscription(subId))
        .thenReturn(Mono.just(subId))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .delete()
        .uri("/subscriptions/$subId")
        .exchange()
        .expectStatus().isOk
    }
  }

  @Nested
  @DisplayName("Full Lifecycle via HTTP")
  inner class FullLifecycle {

    @Test
    fun `should walk through create-verify-activate-deactivate lifecycle`() {
      val subId = objectId()
      val callbackId = objectId()

      // Step 1: Create subscription (DRAFT)
      val draftSub = testSubscription(id = subId, status = SubscriptionStatus.DRAFT)
      whenever(subscriptionService.createSubscription(any()))
        .thenReturn(Mono.just(draftSub))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CreateSubscriptionRequest(TEST_TOPIC, callbackId))
        .exchange()
        .expectStatus().isCreated
        .expectBody()
        .jsonPath("$.statusUpdate.status").isEqualTo("DRAFT")

      // Step 2: Verify subscription callback
      val verifyResponse = ResponseEntity.ok().body("""{"verified":true}""".toByteArray())
      whenever(subscriptionService.verifySubscription(eq(subId), any()))
        .thenReturn(Mono.just(verifyResponse))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/verify")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(VerifySubscriptionRequest("test-payload", emptyMap()))
        .exchange()
        .expectStatus().isOk

      // Step 3: Activate subscription
      whenever(subscriptionService.activateSubscription(subId))
        .thenReturn(Mono.just(SubscriptionStatus.ACTIVATED))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/activate")
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("ACTIVATED")

      // Step 4: Deactivate subscription
      whenever(subscriptionService.deactivateSubscription(eq(subId), any()))
        .thenReturn(Mono.just(SubscriptionStatus.DEACTIVATED))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/deactivate")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(ReasonRequest("done testing"))
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("DEACTIVATED")
    }

    @Test
    fun `should handle block and unblock lifecycle after failed callback`() {
      val subId = objectId()

      // Step 1: Block the subscription (simulating failed callback)
      whenever(subscriptionService.blockSubscription(eq(subId), any()))
        .thenReturn(Mono.just(StatusUpdate(SubscriptionStatus.BLOCKED, "Callback failed after retries", FIXED_TIME)))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .patch()
        .uri("/subscriptions/$subId/block")
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("BLOCKED")

      // Step 2: Unblock (re-activate) the subscription
      whenever(subscriptionService.unblockSubscription(subId))
        .thenReturn(Mono.just(SubscriptionStatus.ACTIVATED))

      webTestClient
        .mutateWith(mockUser("consumer@test.com").authorities(org.springframework.security.core.authority.SimpleGrantedAuthority("WH_CONSUMER")))
        .post()
        .uri("/subscriptions/$subId/unblock")
        .exchange()
        .expectStatus().isOk
        .expectBody(String::class.java)
        .isEqualTo("ACTIVATED")
    }
  }
}
