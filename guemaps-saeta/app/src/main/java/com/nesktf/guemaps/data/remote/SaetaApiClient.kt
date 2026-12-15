package com.nesktf.guemaps.data.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.nesktf.guemaps.data.model.BusGroupsResponse
import com.nesktf.guemaps.data.model.BusPosResponse
import com.nesktf.guemaps.data.model.BusRouteResponse
import com.nesktf.guemaps.data.model.CardBalance
import com.nesktf.guemaps.data.model.CardBalanceDeserializer
import com.nesktf.guemaps.data.model.CardBalanceResponse
import com.nesktf.guemaps.data.model.ConfigResponse
import com.nesktf.guemaps.data.model.MonederoWrapper
import com.nesktf.guemaps.data.model.MonederoWrapperDeserializer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class InMemoryCookieJar : CookieJar {
    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val host = url.host
        val current = cookieStore.getOrPut(host) { mutableListOf() }
        cookies.forEach { newCookie ->
            current.removeAll { it.name == newCookie.name }
            current.add(newCookie)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        return cookieStore[url.host]?.filter { !it.hasExpired() } ?: emptyList()
    }

    fun clear() {
        cookieStore.clear()
    }

    private fun Cookie.hasExpired(): Boolean {
        return expiresAt < System.currentTimeMillis()
    }
}

class SaetaApiClient(
    private val client: OkHttpClient = createDefaultClient(),
    private val gson: Gson = createDefaultGson(),
    private val baseUrl: String = BASE_URL
) {
    private val apiRestUrl: String = "${baseUrl.trimEnd('/')}/rest"

    companion object {
        const val BASE_URL = "https://salta.miredbus.com.ar"
        const val API_REST_URL = "$BASE_URL/rest"

        fun createDefaultGson(): Gson {
            return GsonBuilder()
                .registerTypeAdapter(CardBalance::class.java, CardBalanceDeserializer())
                .registerTypeAdapter(MonederoWrapper::class.java, MonederoWrapperDeserializer())
                .create()
        }

        fun createDefaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .cookieJar(InMemoryCookieJar())
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36")
                        .header("Accept", "application/json, image/png, */*")
                        .build()
                    chain.proceed(request)
                }
                .addInterceptor(RawResponseRecorder) // TEMPORAL (Etapa 0-B): se elimina tras verificar datos
                .build()
        }
    }

    private fun <T> executeJsonGet(
        url: String,
        clazz: Class<T>,
        errorCodeExtractor: (T) -> Int
    ): Result<T> {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return@use Result.failure(SaetaApiException.HttpError(response.code))
            }

            val body = response.body?.string()
            if (body.isNullOrBlank()) {
                return@use Result.failure(SaetaApiException.InvalidResponse("Respuesta vacía del servidor"))
            }

            val parsed = gson.fromJson(body, clazz)
                ?: return@use Result.failure(SaetaApiException.InvalidResponse("Respuesta JSON nula del servidor"))

            val serviceError = SaetaApiErrorParser.parseServiceError(errorCodeExtractor(parsed))
            if (serviceError != null) {
                return@use Result.failure(serviceError)
            }

            Result.success(parsed)
        }
    }

    suspend fun fetchBusGroups(): Result<BusGroupsResponse> = withContext(Dispatchers.IO) {
        try {
            executeJsonGet(
                url = "$apiRestUrl/gruposLineas",
                clazz = BusGroupsResponse::class.java,
                errorCodeExtractor = { it.error }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(SaetaApiErrorParser.classifyThrowable(e))
        }
    }

    suspend fun fetchBusRoute(lineId: String): Result<BusRouteResponse> = withContext(Dispatchers.IO) {
        try {
            executeJsonGet(
                url = "$apiRestUrl/rutaLinea/$lineId",
                clazz = BusRouteResponse::class.java,
                errorCodeExtractor = { it.error }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(SaetaApiErrorParser.classifyThrowable(e))
        }
    }

    suspend fun fetchActiveBuses(lineId: String): Result<BusPosResponse> = withContext(Dispatchers.IO) {
        try {
            executeJsonGet(
                url = "$apiRestUrl/posicionesBuses/$lineId",
                clazz = BusPosResponse::class.java,
                errorCodeExtractor = { it.error }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(SaetaApiErrorParser.classifyThrowable(e))
        }
    }

    suspend fun fetchCaptcha(): Result<Bitmap> = withContext(Dispatchers.IO) {
        try {
            val msecs = System.currentTimeMillis()
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/captcha.png?time=$msecs")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("Failed to load captcha image: ${response.code}"))
                }

                val inputStream = response.body?.byteStream()
                    ?: return@withContext Result.failure(IOException("Empty captcha body"))

                val bitmap = BitmapFactory.decodeStream(inputStream)
                    ?: return@withContext Result.failure(IOException("Failed to decode captcha bitmap"))

                Result.success(bitmap)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkCardBalance(cardNumber: String, captcha: String): Result<CardBalanceResponse> = withContext(Dispatchers.IO) {
        try {
            val cleanCard = cardNumber.trim()
            val cleanCaptcha = captcha.trim()
            val request = Request.Builder()
                .url("$apiRestUrl/getSaldoCaptcha/$cleanCard/$cleanCaptcha")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("HTTP error code ${response.code}"))
                }

                val body = response.body?.string()
                    ?: return@withContext Result.failure(IOException("Empty response body"))

                runCatching { android.util.Log.d("SaetaApiClient", "Card balance response: $body") }
                val result = gson.fromJson(body, CardBalanceResponse::class.java)
                    ?: return@withContext Result.failure(IOException("Empty card balance response"))
                Result.success(result)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchConfig(): Result<ConfigResponse> = withContext(Dispatchers.IO) {
        try {
            executeJsonGet(
                url = "$apiRestUrl/getConfiguracion",
                clazz = ConfigResponse::class.java,
                errorCodeExtractor = { it.error }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(SaetaApiErrorParser.classifyThrowable(e))
        }
    }
}

