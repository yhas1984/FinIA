package com.gastos.common.image

/**
 * Devuelve la potencia de 2 mínima para que el lado mayor de la imagen decodificada no supere
 * [maxDimension]. Así una foto de cámara o un PDF renderizado nunca se cargan completos en memoria
 * solo para mostrarse como miniatura o vista previa.
 */
fun calculateImageSampleSize(width: Int, height: Int, maxDimension: Int): Int {
    require(width > 0 && height > 0) { "Image dimensions must be positive" }
    require(maxDimension > 0) { "Maximum image dimension must be positive" }
    var sampleSize = 1
    val longestSide = maxOf(width, height).toLong()
    while (longestSide / sampleSize > maxDimension.toLong()) {
        val next = sampleSize * 2
        if (next <= 0) break
        sampleSize = next
    }
    return sampleSize
}
