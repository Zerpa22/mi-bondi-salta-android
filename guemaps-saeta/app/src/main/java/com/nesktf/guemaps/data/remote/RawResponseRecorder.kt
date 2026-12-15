package com.nesktf.guemaps.data.remote

import android.content.Context
import android.util.Log
import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject
import java.io.File

/**
 * TEMPORAL (Etapa 0, opción B): registra las respuestas reales de la API para analizarlas
 * (qué es `interno`, forma de los recorridos, frecuencia de actualización, etc.).
 *
 * - Solo funciona en compilaciones de depuración (ver `GuemapsApplication.onCreate`).
 * - Solo guarda tres endpoints públicos: `gruposLineas`, `rutaLinea/{id}` y `posicionesBuses/{id}`.
 *   No guarda cookies, ubicación del usuario ni ningún otro dato personal.
 * - Escribe en la carpeta propia de la app: `Android/data/<applicationId>/files/capturas/`.
 *     - `catalogo.jsonl`: líneas y recorridos (una sola vez por inicio de la app).
 *     - `posiciones.jsonl`: cada respuesta de posiciones, con hora (`t`, en milisegundos).
 *   Cada línea del archivo es un JSON: {"t":..., "path":..., "code":..., "ms":..., "body":"..."}.
 * - Nunca debe afectar a la app: cualquier error se ignora.
 *
 * Se elimina cuando termine la verificación de datos (borrar este archivo, la línea
 * `addInterceptor(RawResponseRecorder)` en `SaetaApiClient` y el bloque en `GuemapsApplication`).
 */
object RawResponseRecorder : Interceptor {

    private const val TAG = "RawResponseRecorder"
    private const val MAX_BODY_BYTES = 4L * 1024 * 1024
    private const val MAX_CATALOG_FILE_BYTES = 40L * 1024 * 1024
    private const val MAX_POSITIONS_FILE_BYTES = 20L * 1024 * 1024

    @Volatile
    private var catalogFile: File? = null

    @Volatile
    private var positionsFile: File? = null

    private val lock = Any()
    private val catalogPathsSeen = HashSet<String>()

    fun enable(context: Context) {
        try {
            val dir = context.getExternalFilesDir("capturas") ?: return
            if (!dir.exists()) dir.mkdirs()
            catalogFile = File(dir, "catalogo.jsonl")
            positionsFile = File(dir, "posiciones.jsonl")
            Log.i(TAG, "Grabando respuestas en: ${dir.absolutePath}")
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo activar el registrador: ${e.message}")
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val startNs = System.nanoTime()
        val response = chain.proceed(chain.request())
        val tookMs = (System.nanoTime() - startNs) / 1_000_000L
        try {
            record(response, tookMs)
        } catch (_: Exception) {
            // El registrador nunca debe afectar el funcionamiento de la app.
        }
        return response
    }

    private fun record(response: Response, tookMs: Long) {
        val positions = positionsFile ?: return
        val catalog = catalogFile ?: return

        val path = response.request.url.encodedPath
        val isPositions = path.contains("/rest/posicionesBuses/")
        val isCatalog = path.contains("/rest/gruposLineas") || path.contains("/rest/rutaLinea/")
        if (!isPositions && !isCatalog) return

        // peekBody copia el contenido sin consumirlo: la app recibe la respuesta intacta.
        val body = response.peekBody(MAX_BODY_BYTES).string()
        val line = JSONObject()
            .put("t", System.currentTimeMillis())
            .put("path", path)
            .put("code", response.code)
            .put("ms", tookMs)
            .put("body", body)
            .toString() + "\n"

        synchronized(lock) {
            if (isPositions) {
                if (positions.length() < MAX_POSITIONS_FILE_BYTES) positions.appendText(line)
            } else if (catalogPathsSeen.add(path)) {
                if (catalog.length() < MAX_CATALOG_FILE_BYTES) catalog.appendText(line)
            }
        }
    }
}
