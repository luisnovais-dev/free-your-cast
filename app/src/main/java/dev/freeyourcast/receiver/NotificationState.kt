package dev.freeyourcast.receiver

/** Estado exibido na notificação do receptor. A string de cada estado vem de res/values. */
enum class NotificationState {
    STOPPED,
    WAITING,
    ACTIVE;

    companion object {
        /** Só diz "em escuta" quando o grupo está formado (C-25). */
        fun of(running: Boolean, groupActive: Boolean): NotificationState = when {
            !running -> STOPPED
            groupActive -> ACTIVE
            else -> WAITING
        }
    }
}
