package com.hookiesolutions.webhookie.subscription.service

import com.hookiesolutions.webhookie.common.model.dto.StatusUpdate
import com.hookiesolutions.webhookie.subscription.domain.Application
import com.hookiesolutions.webhookie.subscription.domain.BlockedSubscriptionMessageRepository
import com.hookiesolutions.webhookie.subscription.domain.Subscription
import com.hookiesolutions.webhookie.subscription.domain.SubscriptionRepository
import com.hookiesolutions.webhookie.subscription.domain.callback.Callback
import com.hookiesolutions.webhookie.subscription.domain.callback.CallbackRepository
import com.hookiesolutions.webhookie.subscription.service.factory.ConversionsFactory
import com.hookiesolutions.webhookie.subscription.service.model.subscription.CreateSubscriptionRequest
import com.hookiesolutions.webhookie.subscription.service.state.SubscriptionStateManager
import com.hookiesolutions.webhookie.subscription.service.verifier.SubscriptionVerifier
import com.hookiesolutions.webhookie.webhook.service.WebhookApiServiceDelegate
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.slf4j.Logger
import org.springframework.http.HttpMethod
import org.springframework.messaging.MessageChannel
import reactor.core.publisher.Mono
import reactor.test.StepVerifier
import java.time.Instant

class SubscriptionServiceTest {
  private val log = mockk<Logger>(relaxed = true)
  private val securityHandler = mockk<com.hookiesolutions.webhookie.security.service.SecurityHandler>()
  private val timeMachine = mockk<com.hookiesolutions.webhookie.common.service.TimeMachine>()
  private val signor = mockk<SubscriptionSignor>()
  private val factory = mockk<ConversionsFactory>()
  private val repository = mockk<SubscriptionRepository>()
  private val bsmRepository = mockk<BlockedSubscriptionMessageRepository>()
  private val callbackRepository = mockk<CallbackRepository>()
  private val applicationRepository = mockk<com.hookiesolutions.webhookie.subscription.domain.ApplicationRepository>()
  private val stateManager = mockk<SubscriptionStateManager>()
  private val subscriptionVerifier = mockk<SubscriptionVerifier>()
  private val unblockedSubscriptionChannel = mockk<MessageChannel>(relaxed = true)
  private val subscriptionActivatedChannel = mockk<MessageChannel>(relaxed = true)
  private val subscriptionDeactivatedChannel = mockk<MessageChannel>(relaxed = true)
  private val webhookServiceDelegate = mockk<WebhookApiServiceDelegate>()

  private val service = SubscriptionService(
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

  @Test
  fun `createSubscription saves when no draft exists`() {
    val request = CreateSubscriptionRequest(topic = "orders.created", callbackId = "callback-1")
    val callback = Callback(
      name = "callback",
      applicationId = "app-1",
      httpMethod = HttpMethod.POST,
      url = "https://example.com/callback"
    )
    callback.id = "callback-1"

    val application = Application(
      name = "Orders",
      description = null,
      entity = "entity-1",
      managers = setOf("user@example.com")
    )
    application.id = "app-1"

    val subscription = Subscription(
      topic = request.topic,
      application = application.details(),
      callback = callback.details(),
      statusUpdate = StatusUpdate.draft(Instant.now())
    )
    subscription.id = "sub-1"

    every { callbackRepository.findById(request.callbackId) } returns Mono.just(callback)
    every { applicationRepository.findByIdVerifyingReadAccess(callback.applicationId) } returns Mono.just(application)
    every { factory.createSubscription(application, callback, request) } returns subscription
    every { repository.findDraftSubscription(request.topic, callback.id!!) } returns Mono.empty()
    every { repository.save(subscription) } returns Mono.just(subscription)

    StepVerifier.create(service.createSubscription(request))
      .expectNext(subscription)
      .verifyComplete()

    verify(exactly = 1) { repository.save(subscription) }
  }

  @Test
  fun `createSubscription returns existing draft when present`() {
    val request = CreateSubscriptionRequest(topic = "orders.created", callbackId = "callback-1")
    val callback = Callback(
      name = "callback",
      applicationId = "app-1",
      httpMethod = HttpMethod.POST,
      url = "https://example.com/callback"
    )
    callback.id = "callback-1"

    val application = Application(
      name = "Orders",
      description = null,
      entity = "entity-1",
      managers = setOf("user@example.com")
    )
    application.id = "app-1"

    val existing = Subscription(
      topic = request.topic,
      application = application.details(),
      callback = callback.details(),
      statusUpdate = StatusUpdate.draft(Instant.now())
    )
    existing.id = "sub-1"

    every { callbackRepository.findById(request.callbackId) } returns Mono.just(callback)
    every { applicationRepository.findByIdVerifyingReadAccess(callback.applicationId) } returns Mono.just(application)
    every { factory.createSubscription(application, callback, request) } returns existing
    every { repository.findDraftSubscription(request.topic, callback.id!!) } returns Mono.just(existing)

    StepVerifier.create(service.createSubscription(request))
      .expectNext(existing)
      .verifyComplete()

    verify(exactly = 0) { repository.save(any()) }
  }
}
