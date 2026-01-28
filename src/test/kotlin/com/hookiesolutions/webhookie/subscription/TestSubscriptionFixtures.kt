package com.hookiesolutions.webhookie.subscription

import com.hookiesolutions.webhookie.common.message.ConsumerMessage
import com.hookiesolutions.webhookie.common.model.dto.ApplicationDetails
import com.hookiesolutions.webhookie.common.model.dto.CallbackDTO
import com.hookiesolutions.webhookie.common.model.dto.StatusUpdate
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionDTO
import com.hookiesolutions.webhookie.common.model.dto.SubscriptionStatus
import com.hookiesolutions.webhookie.subscription.domain.Application
import com.hookiesolutions.webhookie.subscription.domain.BlockedSubscriptionMessage
import com.hookiesolutions.webhookie.subscription.domain.Subscription
import com.hookiesolutions.webhookie.subscription.domain.callback.Callback
import com.hookiesolutions.webhookie.subscription.domain.callback.CallbackDetails
import com.hookiesolutions.webhookie.subscription.domain.callback.CallbackEditStatus
import org.bson.types.ObjectId
import org.springframework.http.HttpMethod
import java.time.Instant

object TestSubscriptionFixtures {

  val TEST_TOPIC = "order.created"
  val TEST_ENTITY = "test-entity"
  val TEST_USER_EMAIL = "consumer@test.com"
  val TEST_PROVIDER_EMAIL = "provider@test.com"
  val FIXED_TIME: Instant = Instant.parse("2024-01-15T10:30:00Z")

  fun objectId(): String = ObjectId().toHexString()

  fun testApplication(
    id: String = objectId(),
    name: String = "Test Application",
    entity: String = TEST_ENTITY,
    managers: Set<String> = setOf(TEST_USER_EMAIL)
  ): Application {
    val app = Application(name, "Test Description", entity, managers)
    app.id = id
    app.version = 0L
    return app
  }

  fun testCallback(
    id: String = objectId(),
    applicationId: String = objectId(),
    name: String = "Test Callback",
    httpMethod: HttpMethod = HttpMethod.POST,
    url: String = "https://example.com/webhook"
  ): Callback {
    val callback = Callback(name, applicationId, httpMethod, url)
    callback.id = id
    callback.version = 0L
    return callback
  }

  fun testCallbackDetails(
    callbackId: String = objectId(),
    name: String = "Test Callback",
    httpMethod: HttpMethod = HttpMethod.POST,
    url: String = "https://example.com/webhook"
  ): CallbackDetails {
    return CallbackDetails(callbackId, name, httpMethod, url)
  }

  fun testApplicationDetails(
    applicationId: String = objectId(),
    name: String = "Test Application",
    entity: String = TEST_ENTITY
  ): ApplicationDetails {
    return ApplicationDetails(applicationId, name, entity)
  }

  fun testSubscription(
    id: String = objectId(),
    topic: String = TEST_TOPIC,
    application: ApplicationDetails = testApplicationDetails(),
    callback: CallbackDetails = testCallbackDetails(),
    status: SubscriptionStatus = SubscriptionStatus.DRAFT,
    time: Instant = FIXED_TIME
  ): Subscription {
    val subscription = Subscription(
      topic,
      application,
      callback,
      statusUpdate = StatusUpdate(status, null, time)
    )
    subscription.id = id
    subscription.version = 0L
    return subscription
  }

  fun testCallbackDTO(
    callbackId: String = objectId(),
    name: String = "Test Callback",
    httpMethod: HttpMethod = HttpMethod.POST,
    url: String = "https://example.com/webhook"
  ): CallbackDTO {
    return CallbackDTO(callbackId, name, httpMethod, url, CallbackEditStatus.OPEN, null)
  }

  fun testSubscriptionDTO(
    subscriptionId: String = objectId(),
    application: ApplicationDetails = testApplicationDetails(),
    topic: String = TEST_TOPIC,
    callback: CallbackDTO = testCallbackDTO(),
    status: SubscriptionStatus = SubscriptionStatus.DRAFT,
    time: Instant = FIXED_TIME
  ): SubscriptionDTO {
    return SubscriptionDTO(subscriptionId, application, topic, callback, StatusUpdate(status, null, time))
  }

  fun testConsumerMessage(
    traceId: String = objectId(),
    topic: String = TEST_TOPIC,
    contentType: String = "application/json",
    authorizedSubscribers: Set<String> = setOf(TEST_ENTITY),
    payload: ByteArray = """{"orderId":"123"}""".toByteArray(),
    headers: Map<String, Any> = mapOf("Content-Type" to "application/json")
  ): ConsumerMessage {
    return ConsumerMessage(traceId, topic, contentType, authorizedSubscribers, payload, headers)
  }

  fun testBlockedSubscriptionMessage(
    id: String = objectId(),
    subscriptionDTO: SubscriptionDTO = testSubscriptionDTO(),
    consumerMessage: ConsumerMessage = testConsumerMessage(),
    spanId: String = objectId()
  ): BlockedSubscriptionMessage {
    val bsm = BlockedSubscriptionMessage(
      spanId,
      consumerMessage,
      subscriptionDTO,
      totalNumberOfTries = 3,
      blockedDetails = StatusUpdate(SubscriptionStatus.BLOCKED, "Callback failed", FIXED_TIME)
    )
    bsm.id = id
    return bsm
  }
}
