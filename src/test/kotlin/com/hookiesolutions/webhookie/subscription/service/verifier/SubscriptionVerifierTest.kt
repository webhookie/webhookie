package com.hookiesolutions.webhookie.subscription.service.verifier

import com.hookiesolutions.webhookie.common.model.dto.ApplicationDetails
import com.hookiesolutions.webhookie.common.model.dto.StatusUpdate
import com.hookiesolutions.webhookie.subscription.domain.Subscription
import com.hookiesolutions.webhookie.subscription.domain.callback.CallbackDetails
import com.hookiesolutions.webhookie.subscription.service.model.subscription.VerifySubscriptionRequest
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.slf4j.Logger
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import reactor.core.publisher.Mono
import reactor.test.StepVerifier
import java.time.Instant

class SubscriptionVerifierTest {
  private val requestValidator = mockk<RequestValidator>()
  private val log = mockk<Logger>(relaxed = true)
  private val verifier = SubscriptionVerifier(log, requestValidator)

  @Test
  fun `verify delegates to request validator with subscription callback data`() {
    val callback = CallbackDetails(
      callbackId = "callback-1",
      name = "Callback",
      httpMethod = HttpMethod.POST,
      url = "https://example.com/callback",
      securityScheme = null
    )
    val subscription = Subscription(
      topic = "orders.created",
      application = ApplicationDetails("app-1", "Orders", "entity-1"),
      callback = callback,
      statusUpdate = StatusUpdate.draft(Instant.now())
    )
    subscription.id = "sub-1"

    val request = VerifySubscriptionRequest(
      payload = "{\"status\":\"ok\"}",
      headers = mapOf("x-request" to "value")
    )
    val response = ResponseEntity.ok("ok".toByteArray())

    every { requestValidator.validateRequest(any()) } returns Mono.just(response)

    StepVerifier.create(verifier.verify(subscription, request))
      .expectNext(response)
      .verifyComplete()

    verify {
      requestValidator.validateRequest(withArg { sampleRequest ->
        assert(sampleRequest.url == callback.url)
        assert(sampleRequest.payload == request.payload)
        assert(sampleRequest.headers == request.headers)
        assert(sampleRequest.httpMethod == callback.httpMethod)
      })
    }
  }
}
