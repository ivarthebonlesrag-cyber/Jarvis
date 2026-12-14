package com.example.ai

import com.example.BuildConfig
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor

object AiHttpClientFactory {
  fun create(): OkHttpClient {
    val builder =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)

    if (BuildConfig.DEBUG) {
      val logging =
          HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
            redactHeader("Authorization")
            redactHeader("x-goog-api-key")
          }
      builder.addInterceptor(logging)
    }
    return builder.build()
  }
}
