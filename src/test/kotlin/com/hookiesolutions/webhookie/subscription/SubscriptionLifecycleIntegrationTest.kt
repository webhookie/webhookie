package com.hookiesolutions.webhookie.subscription

import com.hookiesolutions.webhookie.common.Constants.Queue.Headers.Companion.WH_HEADER_TOPIC
import com.hookiesolutions.webhookie.common.model.dto.CallbackDTO
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionDTO
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionStatus
import com.hookiesolutions.webhookie.common.model.dto.WebhookApiDetails
import com.hookiesolutions.webhookie.security.jwt.WebhookieJwtAuthenticationToken
import com.hookiesolutions.webhookie.subscription.service.model.ApplicationRequest
import com.hookiesolutions.webhookie.subscription.service.model.CallbackRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.CreateSubscriptionRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.VerifySubscriptionRequest
import com.hookiesolutions.webhookie.subscription.domain.SubscriptionRepository
import com.hookiesolutions.webhookie.support.MongoTestContainer
import com.hookiesolutions.webhookie.support.TestSecurityConfig
import com.hookiesolutions.webhookie.webhook.service.WebhookApiServiceDelegate
import io.netty.handler.codec.http.HttpResponseStatus
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.reactive.server.WebTestClient
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.netty.http.server.HttpServer
import reactor.netty.http.server.HttpServerResponse
import reactor.test.StepVerifier
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Import(TestSecurityConfig::class)
@TestPropertySource(
  properties = [
    "webhookie.subscription.retry.initial-interval=0",
    "webhookie.subscription.retry.multiplier=1",
    "webhookie.subscription.retry.max-retry=1"
  ]
)
class SubscriptionLifecycleIntegrationTest : MongoTestContainer() {
  @Autowired
  private lateinit var webTestClient: WebTestClient

  @Autowired
  private lateinit var subscriptionRepository: SubscriptionRepository

  @MockBean
  private lateinit var webhookApiServiceDelegate: WebhookApiServiceDelegate

  private val servers = mutableListOf<CallbackServer>()

  @BeforeEach
  fun setUp() {
    Mockito.`when`(webhookApiServiceDelegate.webhookApiDetailsByTopic(anyString()))
      .thenAnswer { invocation ->
        Mono.just(WebhookApiDetails(false, listOf(invocation.getArgument(0))))
      }
    Mockito.`when`(webhookApiServiceDelegate.providerTopics())
      .thenReturn(Mono.just(listOf("orders.created")))
  }

  @AfterEach
  fun tearDown() {
    servers.forEach { it.stop() }
    servers.clear()
  }

  @Test
  fun `creates verifies activates and delivers webhook`() {
    val server = callbackServer { HttpResponseStatus.OK }
    val consumer = consumerClient()
    val provider = providerClient()

    val application = createApplication(consumer)
    val callback = createCallback(consumer, application.id!!, server.url)
    val subscription = createSubscription(consumer, callback.id)

    consumer.post()
      .uri("/subscriptions/${subscription.subscriptionId}/verify")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(VerifySubscriptionRequest("{\"hello\":\"world\"}", emptyMap()))
      .exchange()
      .expectStatus().isOk

    consumer.post()
      .uri("/subscriptions/${subscription.subscriptionId}/activate")
      .exchange()
      .expectStatus().isOk
      .expectBody(String::class.java)
      .isEqualTo(SubscriptionStatus.ACTIVATED.name)

    StepVerifier.create(subscriptionRepository.findById(subscription.subscriptionId))
      .assertNext { stored ->
        assert(stored.statusUpdate.status == SubscriptionStatus.ACTIVATED)
      }
      .verifyComplete()

    provider.post()
      .uri("/ingress/event")
      .contentType(MediaType.APPLICATION_JSON)
      .header(WH_HEADER_TOPIC, "orders.created")
      .bodyValue("{\"event\":\"delivered\"}")
      .exchange()
      .expectStatus().isOk

    waitForRequests(server, expected = 2)
  }

  @Test
  fun `retries failed delivery before succeeding`() {
    val server = callbackServer { attempt ->
      if (attempt == 2) {
        HttpResponseStatus.INTERNAL_SERVER_ERROR
      } else {
        HttpResponseStatus.OK
      }
    }
    val consumer = consumerClient()
    val provider = providerClient()

    val application = createApplication(consumer)
    val callback = createCallback(consumer, application.id!!, server.url)
    val subscription = createSubscription(consumer, callback.id)

    consumer.post()
      .uri("/subscriptions/${subscription.subscriptionId}/verify")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(VerifySubscriptionRequest("{\"hello\":\"world\"}", emptyMap()))
      .exchange()
      .expectStatus().isOk

    consumer.post()
      .uri("/subscriptions/${subscription.subscriptionId}/activate")
      .exchange()
      .expectStatus().isOk

    provider.post()
      .uri("/ingress/event")
      .contentType(MediaType.APPLICATION_JSON)
      .header(WH_HEADER_TOPIC, "orders.created")
      .bodyValue("{\"event\":\"retry\"}")
      .exchange()
      .expectStatus().isOk

    waitForRequests(server, expected = 3)
  }

  @Test
  fun `rejects invalid subscription requests`() {
    val consumer = consumerClient()

    consumer.post()
      .uri("/subscriptions")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(CreateSubscriptionRequest("", "not-an-object-id"))
      .exchange()
      .expectStatus().isBadRequest
  }

  private fun waitForRequests(server: CallbackServer, expected: Int) {
    StepVerifier.create(
      Flux.interval(Duration.ofMillis(50))
        .map { server.requestCount.get() }
        .filter { it >= expected }
        .next()
        .timeout(Duration.ofSeconds(5))
    )
      .expectNextMatches { it >= expected }
      .verifyComplete()
  }

  private fun createApplication(client: WebTestClient): com.hookiesolutions.webhookie.subscription.domain.Application {
    return client.post()
      .uri("/applications")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(ApplicationRequest(name = "Orders", description = "Order service"))
      .exchange()
      .expectStatus().isCreated
      .expectBody(com.hookiesolutions.webhookie.subscription.domain.Application::class.java)
      .returnResult()
      .responseBody!!
  }

  private fun createCallback(client: WebTestClient, applicationId: String, url: String): CallbackDTO {
    return client.post()
      .uri("/applications/$applicationId/callbacks")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(CallbackRequest("callback", HttpMethod.POST, url, null))
      .exchange()
      .expectStatus().isCreated
      .expectBody(CallbackDTO::class.java)
      .returnResult()
      .responseBody!!
  }

  private fun createSubscription(client: WebTestClient, callbackId: String): SubscriptionDTO {
    return client.post()
      .uri("/subscriptions")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(CreateSubscriptionRequest("orders.created", callbackId))
      .exchange()
      .expectStatus().isCreated
      .expectBody(SubscriptionDTO::class.java)
      .returnResult()
      .responseBody!!
  }

  private fun consumerClient(): WebTestClient {
    return webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(authToken("ROLE_CONSUMER")))
  }

  private fun providerClient(): WebTestClient {
    return webTestClient.mutateWith(SecurityMockServerConfigurers.mockAuthentication(authToken("ROLE_PROVIDER")))
  }

  private fun authToken(role: String): WebhookieJwtAuthenticationToken {
    val jwt = Jwt.withTokenValue("test-token")
      .header("alg", "none")
      .claim("sub", "user@example.com")
      .claim("entity", "entity-1")
      .issuedAt(Instant.now())
      .expiresAt(Instant.now().plusSeconds(600))
      .build()
    return WebhookieJwtAuthenticationToken(
      jwt,
      listOf(SimpleGrantedAuthority(role)),
      listOf("group"),
      "user@example.com",
      "entity-1"
    )
  }

  private fun callbackServer(statusProvider: (Int) -> HttpResponseStatus): CallbackServer {
    val server = CallbackServer(statusProvider)
    servers.add(server)
    return server
  }

  private class CallbackServer(private val statusProvider: (Int) -> HttpResponseStatus) {
    private val server = HttpServer
      .create()
      .host("127.0.0.1")
      .port(0)
      .handle { _, response ->
        val attempt = requestCount.incrementAndGet()
        respond(response, statusProvider(attempt))
      }
      .bindNow()

    val requestCount = AtomicInteger(0)
    val url: String = "http://127.0.0.1:${server.port()}/callback"

    fun stop() {
      server.disposeNow()
    }

    private fun respond(response: HttpServerResponse, status: HttpResponseStatus): Mono<Void> {
      return response.status(status)
        .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE)
        .sendString(Mono.just("ok"))
        .then()
    }
  }
}
