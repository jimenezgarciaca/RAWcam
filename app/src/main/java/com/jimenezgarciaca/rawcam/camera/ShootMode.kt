package com.jimenezgarciaca.rawcam.camera

/** Temporizador especial: disparar cuando el móvil esté quieto. */
const val TIMER_STILL = -1

/** Modo de disparo. [help] lo explica en una frase dentro de la app. */
enum class ShootMode(val label: String, val help: String) {
    AUTO("Automático", "La app elige velocidad e ISO. Tú, el encuadre, el enfoque y el brillo."),
    MANUAL("Manual", "Tú eliges velocidad, ISO y enfoque. Lo que dejes en automático lo pone la app."),
    HDR("HDR", "Varias fotos con distinta luz, para juntarlas en escenas con mucho contraste."),
    DENOISE("Menos ruido", "Varias fotos iguales, para juntarlas y quitar ruido."),
    ;

    /** Opciones que se pueden cambiar en este modo, en orden. */
    val options: List<ShotOption>
        get() = when (this) {
            AUTO -> listOf(ShotOption.PRIORITY, ShotOption.METERING, ShotOption.TIMER)
            MANUAL -> listOf(ShotOption.METERING, ShotOption.TIMER, ShotOption.DARK)
            HDR -> listOf(ShotOption.FRAMES, ShotOption.STEP, ShotOption.PRIORITY, ShotOption.METERING, ShotOption.TIMER)
            DENOISE -> listOf(ShotOption.FRAMES, ShotOption.PRIORITY, ShotOption.METERING, ShotOption.TIMER, ShotOption.DARK)
        }

    /** Opciones con las que arranca el modo la primera vez. */
    val defaults: ModeOptions
        get() = when (this) {
            HDR -> ModeOptions(frames = 3)
            DENOISE -> ModeOptions(frames = 8)
            else -> ModeOptions()
        }
}

enum class ShotOption(val label: String) {
    FRAMES("Fotos"),
    STEP("Diferencia"),
    PRIORITY("Prioridad"),
    METERING("Medir luz"),
    TIMER("Esperar"),
    DARK("Foto tapada"),
}

/** Opciones propias de cada modo que no son de exposición. Cada modo recuerda las suyas. */
data class ModeOptions(
    /** Fotos por disparo: 1, o las de la serie en HDR (3, 5, 7) y Menos ruido (4, 8). */
    val frames: Int = 1,
    /** Diferencia de luz entre las fotos del HDR, en tercios de EV (2, 3 o 6). */
    val stepThirds: Int = 6,
    /** Segundos de espera antes de disparar, o [TIMER_STILL]. */
    val timer: Int = 0,
    /** Pedir después una foto con el objetivo tapado. */
    val dark: Boolean = false,
)

/** Una elección posible de una opción y cómo quedan los ajustes si se elige. */
class Choice(
    val label: String,
    /** Valor corto para la casilla. */
    val short: String,
    val help: String,
    /** Etiqueta sobre el visor cuando está activa; nula si es lo normal. */
    val chip: String?,
    val selected: Boolean,
    val settings: ShotSettings,
    val options: ModeOptions,
)

fun choicesFor(mode: ShootMode, option: ShotOption, s: ShotSettings, o: ModeOptions): List<Choice> = when (option) {
    ShotOption.FRAMES -> (if (mode == ShootMode.HDR) listOf(3, 5, 7) else listOf(4, 8)).map { n ->
        val help = when {
            mode != ShootMode.HDR -> "cuantas más fotos, menos ruido al juntarlas."
            n == 3 -> "una normal, una más oscura y una más clara."
            else -> "una normal, ${n / 2} más oscuras y ${n / 2} más claras."
        }
        Choice("$n", "$n", help, "$n fotos", o.frames == n, s, o.copy(frames = n))
    }
    ShotOption.STEP -> listOf(
        Triple(2, "0,7 EV", "cada foto recibe 1,6 veces más luz que la anterior."),
        Triple(3, "1 EV", "cada foto recibe el doble de luz que la anterior."),
        Triple(6, "2 EV", "cada foto recibe 4 veces más luz que la anterior."),
    ).map { (thirds, label, help) ->
        Choice(label, label, help, null, o.stepThirds == thirds, s, o.copy(stepThirds = thirds))
    }
    ShotOption.PRIORITY -> listOf(
        Choice(
            "Velocidad rápida", "Rápida", "evita fotos movidas. Si falta luz, sube el ISO.",
            null, !s.minIso, s.copy(minIso = false), o,
        ),
        Choice(
            "ISO mínimo", "ISO mín.", "menos ruido, pero tarda más. Apoya el móvil.",
            "ISO mínimo", s.minIso, s.copy(minIso = true), o,
        ),
    )
    ShotOption.METERING -> MeteringMode.entries.map { m ->
        Choice(
            m.label, m.label, m.help,
            if (m == MeteringMode.AVERAGE) null else m.label,
            s.meteringMode == m, s.copy(meteringMode = m), o,
        )
    }
    ShotOption.TIMER -> listOf(0, 2, 10, TIMER_STILL).map { t ->
        val label = when (t) {
            0 -> "No"
            TIMER_STILL -> "Móvil quieto"
            else -> "$t s"
        }
        val help = when (t) {
            0 -> "dispara al momento."
            TIMER_STILL -> "dispara cuando el móvil deja de moverse, o a los 15 s."
            else -> "tiempo entre pulsar y disparar."
        }
        Choice(label, if (t == TIMER_STILL) "Quieto" else label, help, if (t == 0) null else label, o.timer == t, s, o.copy(timer = t))
    }
    ShotOption.DARK -> listOf(
        Choice("No", "No", "sin foto extra.", null, !o.dark, s, o.copy(dark = false)),
        Choice(
            "Sí", "Sí", "después pide otra con el objetivo tapado, para quitar los puntos brillantes de las fotos largas.",
            "Foto tapada", o.dark, s, o.copy(dark = true),
        ),
    )
}

/** Lo que se avisa sobre el visor: cómo se va a disparar, salvo lo que está en su valor normal. */
fun chipsFor(mode: ShootMode, s: ShotSettings, o: ModeOptions): List<Pair<ShotOption, String>> =
    mode.options.mapNotNull { option ->
        choicesFor(mode, option, s, o).firstOrNull { it.selected }?.chip?.let { option to it }
    }

/**
 * Ajustes con los que un modo puede trabajar: fuera de Manual, velocidad, ISO
 * y enfoque van siempre en automático; en Manual no hay prioridad que elegir.
 */
fun ShotSettings.forMode(mode: ShootMode): ShotSettings =
    if (mode == ShootMode.MANUAL) copy(minIso = false) else copy(shutterAuto = true, isoAuto = true, focusAuto = true)
