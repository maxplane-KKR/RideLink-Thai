package dev.zanderp.opencfmoto

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal data class ParkedBike(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val savedAtMillis: Long,
) {
    val coordinates: String get() = "$latitude,$longitude"

    fun encode(): String = "1|$latitude|$longitude|$accuracyMeters|$savedAtMillis"

    sealed interface Fix {
        data class Ready(val point: ParkedBike) : Fix
        data object Inaccurate : Fix
        data object Unusable : Fix
    }

    companion object {
        private const val MAX_FIX_AGE_MS = 15_000L
        private const val MAX_ACCURACY_METERS = 50f

        fun assessFix(
            latitude: Double,
            longitude: Double,
            accuracyMeters: Float?,
            ageMillis: Long,
            savedAtMillis: Long,
        ): Fix {
            if (!validCoordinates(latitude, longitude) || ageMillis !in 0..MAX_FIX_AGE_MS || savedAtMillis <= 0) {
                return Fix.Unusable
            }
            if (accuracyMeters == null || !accuracyMeters.isFinite() ||
                accuracyMeters <= 0f || accuracyMeters > MAX_ACCURACY_METERS
            ) return Fix.Inaccurate
            return Fix.Ready(ParkedBike(latitude, longitude, accuracyMeters, savedAtMillis))
        }

        fun decode(value: String): ParkedBike? {
            val parts = value.split('|')
            if (parts.size != 5 || parts[0] != "1") return null
            val latitude = parts[1].toDoubleOrNull() ?: return null
            val longitude = parts[2].toDoubleOrNull() ?: return null
            val accuracy = parts[3].toFloatOrNull() ?: return null
            val savedAt = parts[4].toLongOrNull() ?: return null
            return (assessFix(latitude, longitude, accuracy, 0, savedAt) as? Fix.Ready)?.point
        }

        private fun validCoordinates(latitude: Double, longitude: Double): Boolean =
            latitude in -90.0..90.0 && longitude in -180.0..180.0
    }
}

internal class ParkedBikeStore(context: Context) {
    private val path = File(context.noBackupFilesDir, "parked-bike")
    private val file = AtomicFile(path)

    fun read(): ParkedBike? = synchronized(lock) {
        val bytes = try {
            file.readFully()
        } catch (error: FileNotFoundException) {
            if (path.exists()) throw error
            return@synchronized null
        }
        ParkedBike.decode(bytes.toString(Charsets.UTF_8))
            ?: throw IOException("Invalid saved parking location")
    }

    fun save(point: ParkedBike) = synchronized(lock) {
        val output = file.startWrite()
        try {
            output.write(point.encode().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: IOException) {
            file.failWrite(output)
            throw error
        }
        if (read() != point) throw IOException("Parking location was not saved")
    }

    fun clear() = synchronized(lock) {
        file.delete()
        if (path.exists()) throw IOException("Parking location was not deleted")
    }

    private companion object {
        val lock = Any()
    }
}
