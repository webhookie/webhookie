package com.hookiesolutions.webhookie.subscription.config

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.integration.channel.DirectChannel
import org.springframework.integration.channel.FluxMessageChannel
import org.springframework.messaging.MessageChannel

@TestConfiguration
class StubChannelConfig {

  @Bean
  fun unblockedSubscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun subscriptionActivatedChannel(): MessageChannel = DirectChannel()

  @Bean
  fun subscriptionDeactivatedChannel(): MessageChannel = DirectChannel()

  @Bean
  fun subscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun delaySubscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun subscriptionErrorChannel(): MessageChannel = DirectChannel()

  @Bean
  fun missingSubscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun globalSubscriptionErrorChannel(): MessageChannel = DirectChannel()

  @Bean
  fun retrySubscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun signSubscriptionMessageChannel(): MessageChannel = DirectChannel()

  @Bean
  fun noSubscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun blockedSubscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun unsuccessfulSubscriptionChannel(): MessageChannel = DirectChannel()

  @Bean
  fun resendBlockedMessageChannel(): FluxMessageChannel = FluxMessageChannel()
}
