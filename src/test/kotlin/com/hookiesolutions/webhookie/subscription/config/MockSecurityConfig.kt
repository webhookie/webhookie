package com.hookiesolutions.webhookie.subscription.config

import com.hookiesolutions.webhookie.common.Constants.Security.Roles.Companion.ROLE_CONSUMER
import com.hookiesolutions.webhookie.common.Constants.Security.Roles.Companion.ROLE_PROVIDER
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity
import org.springframework.security.config.web.server.ServerHttpSecurity
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.userdetails.MapReactiveUserDetailsService
import org.springframework.security.core.userdetails.User
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.web.server.SecurityWebFilterChain

@TestConfiguration
@EnableWebFluxSecurity
class MockSecurityConfig {

  @Bean
  fun springSecurityFilterChain(http: ServerHttpSecurity): SecurityWebFilterChain {
    return http
      .csrf().disable()
      .authorizeExchange()
      .anyExchange().permitAll()
      .and()
      .build()
  }

  @Bean
  fun userDetailsService(): MapReactiveUserDetailsService {
    val consumer: UserDetails = User.builder()
      .username("consumer@test.com")
      .password("{noop}password")
      .authorities(SimpleGrantedAuthority(ROLE_CONSUMER))
      .build()
    val provider: UserDetails = User.builder()
      .username("provider@test.com")
      .password("{noop}password")
      .authorities(SimpleGrantedAuthority(ROLE_PROVIDER))
      .build()
    return MapReactiveUserDetailsService(consumer, provider)
  }
}
