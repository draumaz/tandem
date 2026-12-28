package xyz.draumaz.tandem

/** Losing the observer or seeing the interface disappear invalidates all stop tokens. */
class Sessions {
    @Volatile var active = false
        private set
    private var token = ""

    @Synchronized fun observe(up: Boolean) {
        active = up
        if (!up) token = ""
    }

    @Synchronized fun claim(id: String) {
        if (active) token = id
    }

    @Synchronized fun canStop(id: String) = active && id.isNotEmpty() && token == id

    @Synchronized fun status() = when {
        !active -> "OFF"
        token.isEmpty() -> "EXTERNAL"
        else -> "OWNED $token"
    }
}
