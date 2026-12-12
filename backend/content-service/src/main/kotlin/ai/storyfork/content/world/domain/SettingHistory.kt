package ai.storyfork.content.world.domain

fun selectSettings(history: List<Setting>, episode: Int, public: Boolean = false, character: String = ""): List<Setting> =
    history.filter { it.fromEpisode<=episode }.associateBy {it.id}.values.filter {
        (it.toEpisode==null || episode<=it.toEpisode) && (!public || it.visibility=="public") &&
            (character.isEmpty() || "*" in it.knownBy || character in it.knownBy)
    }
