package com.nesktf.guemaps.data.remote

import com.google.gson.JsonParseException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed class SaetaApiException(
    override val message: String,
    cause: Throwable? = null
) : IOException(message, cause) {

    class NoConnection(
        message: String = "Sin conexión con el servidor de SAETA",
        cause: Throwable? = null
    ) : SaetaApiException(message, cause)

    class Timeout(
        message: String = "Tiempo de espera agotado al consultar SAETA",
        cause: Throwable? = null
    ) : SaetaApiException(message, cause)

    class HttpError(
        val code: Int,
        message: String = "Error HTTP $code del servidor"
    ) : SaetaApiException(message)

    class InvalidResponse(
        message: String = "Respuesta inválida del servidor",
        cause: Throwable? = null
    ) : SaetaApiException(message, cause)

    class ServiceError(
        val errorCode: Int,
        message: String
    ) : SaetaApiException(message)
}

object SaetaApiErrorParser {

    fun parseServiceError(errorCode: Int): SaetaApiException.ServiceError? {
        return when (errorCode) {
            0 -> null
            98 -> SaetaApiException.ServiceError(
                errorCode = 98,
                message = "Sesión del servicio SAETA suspendida temporalmente"
            )
            99 -> SaetaApiException.ServiceError(
                errorCode = 99,
                message = "Sesión del servicio SAETA expirada"
            )
            100 -> SaetaApiException.ServiceError(
                errorCode = 100,
                message = "Error interno del servicio SAETA (cód. 100)"
            )
            else -> SaetaApiException.ServiceError(
                errorCode = errorCode,
                message = "Error del servicio SAETA (cód. $errorCode)"
            )
        }
    }

    fun classifyThrowable(throwable: Throwable): SaetaApiException {
        return when (throwable) {
            is SaetaApiException -> throwable
            is SocketTimeoutException -> SaetaApiException.Timeout(cause = throwable)
            is InterruptedIOException -> SaetaApiException.Timeout(cause = throwable)
            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException -> SaetaApiException.NoConnection(cause = throwable)
            is JsonParseException -> SaetaApiException.InvalidResponse(cause = throwable)
            else -> SaetaApiException.NoConnection(
                message = "Error de conexión: ${throwable.localizedMessage ?: "desconocido"}",
                cause = throwable
            )
        }
    }

    fun isConnectivityFailure(throwable: Throwable): Boolean {
        val classified = classifyThrowable(throwable)
        return classified is SaetaApiException.NoConnection ||
            classified is SaetaApiException.Timeout ||
            (classified is SaetaApiException.HttpError && classified.code >= 500)
    }

    fun formatUserMessage(throwable: Throwable?): String {
        if (throwable == null) return "Error de conexión"
        val classified = classifyThrowable(throwable)
        return when (classified) {
            is SaetaApiException.NoConnection -> "Error de conexión al consultar SAETA"
            is SaetaApiException.Timeout -> "Tiempo de espera agotado al actualizar"
            is SaetaApiException.HttpError -> "Error del servidor (${classified.code})"
            is SaetaApiException.InvalidResponse -> "Respuesta inesperada del servidor"
            is SaetaApiException.ServiceError -> classified.message
        }
    }
}
