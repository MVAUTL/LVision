package fr.ivision.v3

internal class BatteryAlert(private val label: String, var announced: Boolean = false) {
    var pending: Int? = null
        private set

    fun update(level: Int?) {
        if (level == null || level !in 0..100) return
        if (level >= 20) announced = false
        pending = level.takeIf { it <= 15 && !announced }
    }

    fun phrase() = pending?.let { "Batterie faible $label, $it pour cent." }

    fun delivered() {
        if (pending == null) return
        pending = null
        announced = true
    }
}
