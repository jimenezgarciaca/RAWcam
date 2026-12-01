package com.jimenezgarciaca.rawcam.ui

/*
 * Conversión entre coordenadas 0-1 de la pantalla tal como se ve (u a la
 * derecha, v hacia abajo) y coordenadas del visor en la orientación natural
 * del móvil (vertical). [rotation] es el giro de la pantalla en grados
 * (Display.getRotation): 90 con el móvil girado a la izquierda, 270 a la
 * derecha. El enfoque, el aviso de quemado y la cámara trabajan siempre en
 * coordenadas naturales.
 */

fun displayToNatural(u: Float, v: Float, rotation: Int): Pair<Float, Float> = when (rotation) {
    90 -> (1f - v) to u
    180 -> (1f - u) to (1f - v)
    270 -> v to (1f - u)
    else -> u to v
}

fun naturalToDisplay(u: Float, v: Float, rotation: Int): Pair<Float, Float> = when (rotation) {
    90 -> v to (1f - u)
    180 -> (1f - u) to (1f - v)
    270 -> (1f - v) to u
    else -> u to v
}
