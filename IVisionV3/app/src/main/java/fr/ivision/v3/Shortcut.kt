package fr.ivision.v3

internal enum class Shortcut {
    STOP, LIVE, LOCAL;

    companion object {
        fun choose(busy:Boolean, internet:Boolean, validated:Boolean):Shortcut = when {
            busy -> STOP
            internet && validated -> LIVE
            else -> LOCAL
        }
    }
}
