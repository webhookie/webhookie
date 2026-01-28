package com.hookiesolutions.webhookie.subscription.service.verifier

import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testCallbackDetails
import com.hookiesolutions.webhookie.subscription.TestSubscriptionFixtures.testSubscription
import com.hookiesolutions.webhookie.subscription.service.model.CallbackValidationSampleRequest
import com.hookiesolutions.webhookie.subscription.service.model.subscription.VerifySubscriptionRequest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentCaptor
import org.mockito.Captor
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.capture
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.slf4j.LoggerFactory
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import reactor.core.publisher.Mono
import reactor.test.StepVerifier

@ExtendWith(MockitoExtension::class)
@DisplayName("SubscriptionVerifier")
class SubscriptionVerifierTest {

  private lateinit var verifier: SubscriptionVerifier

  @Mock
  private lateinit var requestValidator: RequestValidator

  @Captor
  private lateinit var sampleRequestCaptor: ArgumentCaptor<CallbackValidationSampleRequest>

  private val log = LoggerFactory.getLogger(SubscriptionVerifier::class.java)

  @BeforeEach
  fun setUp() {
    verifier = SubscriptionVerifier(log, requestValidator)
  }

  @Nested
  @DisplayName("verify")
  inner class Verify {

    @Test
    fun `should build sample request from subscription callback and delegate to validator`() {
      val callbackDetails = testCallbackDetails(
        url = "https://example.com/hook",
        httpMethod = HttpMethod.POST,
        name = "My Callback"
      )
      val subscription = testSubscription(callback = callbackDetails)
      val verifyRequest = VerifySubscriptionRequest("test-body", mapOf("X-Custom" to "header-value"))
      val response = ResponseEntity.ok().body("success".toByteArray())

      whenever(requestValidator.validateRequest(any())).thenReturn(Mono.just(response))

      StepVerifier.create(verifier.verify(subscription, verifyRequest))
        .expectNextMatches { it.statusCodeValue == 200 }
        .verifyComplete()

      verify(requestValidator).validateRequest(capture(sampleRequestCaptor))
      val capturedRequest = sampleRequestCaptor.value
      assert(capturedRequest.url == "https://example.com/hook")
      assert(capturedRequest.httpMethod == HttpMethod.POST)
      assert(capturedRequest.payload == "test-body")
      assert(capturedRequest.headers["X-Custom"] == "header-value")
    }

    @Test
    fun `should propagate callback URL and method from subscription`() {
      val callbackDetails = testCallbackDetails(
        url = "https://other.com/events",
        httpMethod = HttpMethod.PUT
      )
      val subscription = testSubscription(callback = callbackDetails)
      val verifyRequest = VerifySubscriptionRequest("payload", emptyMap())
      val response = ResponseEntity.ok().build<ByteArray>()

      whenever(requestValidator.validateRequest(any())).thenReturn(Mono.just(response))

      StepVerifier.create(verifier.verify(subscription, verifyRequest))
        .expectNextMatches { it.statusCodeValue == 200 }
        .verifyComplete()

      verify(requestValidator).validateRequest(capture(sampleRequestCaptor))
      val capturedRequest = sampleRequestCaptor.value
      assert(capturedRequest.url == "https://other.com/events")
      assert(capturedRequest.httpMethod == HttpMethod.PUT)
    }

    @Test
    fun `should propagate validator errors`() {
      val subscription = testSubscription()
      val verifyRequest = VerifySubscriptionRequest("test", emptyMap())

      whenever(requestValidator.validateRequest(any()))
        .thenReturn(Mono.error(RuntimeException("Connection refused")))

      StepVerifier.create(verifier.verify(subscription, verifyRequest))
        .expectError(RuntimeException::class.java)
        .verify()
    }

    @Test
    fun `should pass headers from verify request through to sample request`() {
      val subscription = testSubscription()
      val headers = mapOf(
        "Authorization" to "Bearer token123",
        "Content-Type" to "application/json",
        "X-Webhook-Secret" to "secret"
      )
      val verifyRequest = VerifySubscriptionRequest("body", headers)
      val response = ResponseEntity.ok().body("ok".toByteArray())

      whenever(requestValidator.validateRequest(any())).thenReturn(Mono.just(response))

      StepVerifier.create(verifier.verify(subscription, verifyRequest))
        .expectNextCount(1)
        .verifyComplete()

      verify(requestValidator).validateRequest(capture(sampleRequestCaptor))
      val capturedRequest = sampleRequestCaptor.value
      assert(capturedRequest.headers.size == 3)
      assert(capturedRequest.headers["Authorization"] == "Bearer token123")
    }

    @Test
    fun `should use callback security scheme from subscription`() {
      val callbackDetails = testCallbackDetails(url = "https://secure.example.com/hook")
      val subscription = testSubscription(callback = callbackDetails)
      val verifyRequest = VerifySubscriptionRequest("data", emptyMap())
      val response = ResponseEntity.ok().build<ByteArray>()

      whenever(requestValidator.validateRequest(any())).thenReturn(Mono.just(response))

      StepVerifier.create(verifier.verify(subscription, verifyRequest))
        .expectNextCount(1)
        .verifyComplete()

      verify(requestValidator).validateRequest(capture(sampleRequestCaptor))
      val capturedRequest = sampleRequestCaptor.value
      assert(capturedRequest.securityScheme == callbackDetails.securityScheme)
    }
  }
}
