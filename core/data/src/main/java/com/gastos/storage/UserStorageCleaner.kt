package com.gastos.storage

import java.io.File
import java.io.IOException

/**
 * Borra recursivamente los directorios y archivos del sandbox de la app que contienen
 * datos del usuario fuera de Room: snapshots de recuperación de Sheets, imágenes de
 * facturas, borradores de documentos, diario de subida a la nube, exportaciones y la
 * cola de sincronización remota.
 *
 * Intenta borrar todas las rutas y, si alguna falla o sigue existiendo, lanza
 * [IOException] al final para que la UI avise de limpieza parcial. Nunca toca Drive,
 * Sheets ni archivos externos al sandbox.
 */
class UserStorageCleaner(
    private val directories: List<File>,
    private val files: List<File> = emptyList(),
    private val deleteDirectory: (File) -> Boolean = { it.deleteRecursively() },
    private val deleteFile: (File) -> Boolean = { it.delete() }
) {

    fun clear() {
        val failures = mutableListOf<String>()
        directories.forEach { directory ->
            if (!directory.exists()) return@forEach
            val deleted = runCatching { deleteDirectory(directory) }.getOrDefault(false)
            if (!deleted || directory.exists()) failures += directory.name
        }
        files.forEach { file ->
            if (!file.exists()) return@forEach
            val deleted = runCatching { deleteFile(file) }.getOrDefault(false)
            if (!deleted || file.exists()) failures += file.name
        }
        if (failures.isNotEmpty()) {
            throw IOException("No se pudieron borrar datos locales: ${failures.joinToString()}")
        }
    }
}
