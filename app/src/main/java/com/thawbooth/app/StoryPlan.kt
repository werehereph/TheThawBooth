package com.thawbooth.app

/** How the camera should move during a shot. */
enum class Move(val label: String) {
    WIDE("Capture a wide view"), PAN("Slowly pan left to right"), TILT("Tilt from top to bottom"),
    CLOSER("Move closer to the subject"), HOLD("Hold the camera still")
}

/** key marks the moments Highlights cares about most. */
class Shot(val text: String, val move: Move, val key: Boolean = false)

class PlannedShot(val text: String, val move: Move, val seconds: Double)

/** Turns format, final length and category into the list of shots to film. */
object StoryPlan {
    // long videos go through the list more than once, each time asking for something different
    private val AGAIN = listOf("Another angle: ", "From much closer: ", "From farther away: ", "One more, new spot: ")

    private fun w(t: String, k: Boolean = false) = Shot(t, Move.WIDE, k)
    private fun p(t: String, k: Boolean = false) = Shot(t, Move.PAN, k)
    private fun t(t: String, k: Boolean = false) = Shot(t, Move.TILT, k)
    private fun c(t: String, k: Boolean = false) = Shot(t, Move.CLOSER, k)
    private fun h(t: String, k: Boolean = false) = Shot(t, Move.HOLD, k)

    // each list is in story order: the first shot always opens the video and the last one always closes it
    private fun shots(category: String, name: String): List<Shot> = when (category) {
        "food" -> listOf(
            w("Start with a wide shot of the restaurant entrance"), t("Show the sign or the name of the place"),
            p("Now capture the restaurant's interior", true), h("Film the menu or what you are choosing"),
            h("Show your table setting"), p("Capture the kitchen, counter or food display"),
            h("Capture the food being served", true), t("Show the whole dish from above", true),
            c("Take a close-up of the food", true), h("Film the drink: pouring, ice or bubbles"),
            c("Capture the first bite or the pull", true), h("Film your honest reaction", true),
            p("Show your companions enjoying the food"), w("End with a last look at the place or the empty plates"))
        "travel" -> listOf(
            w("Start with a wide view that shows where you are", true), h("Film the welcome sign or landmark name"),
            h("Show how you got there: road, boat or walking feet"), p("Pan across the scenery", true),
            t("Tilt up or down the main landmark", true), c("Walk towards the highlight of the place", true),
            c("Capture a detail: texture, flowers or art"), p("Show the street or the people passing by"),
            h("Film local food or a souvenir"), h("Film yourself or your group enjoying the view", true),
            w("Find a second viewpoint"), c("Capture something that surprised you"),
            w("End with the view as you leave, or a sunset", true))
        "activity" -> listOf(
            w("Start with the entrance or the whole venue"), h("Show your ticket, wristband or gear"),
            p("Pan across the rides or activities", true), t("Tilt up the biggest attraction", true),
            h("Film the excitement while waiting your turn"), h("Capture the activity in action", true),
            c("Get close to the faces and reactions", true), h("Film a game, prize or challenge", true),
            h("Show the snacks you had"), p("Capture the crowd and the atmosphere"),
            h("Film your reaction right after", true), w("End with the venue lights or your group leaving"))
        "hotel" -> listOf(
            w("Start with the outside of the hotel"), p("Show the lobby"), h("Film the key card opening the door", true),
            p("Reveal the whole room", true), c("Move towards the bed"), h("Show the view from the window or balcony", true),
            p("Capture the bathroom"), c("Get close-ups of the amenities"), p("Show the pool, gym or lounge", true),
            t("Film the breakfast or dining spread", true), h("Film yourself relaxing", true),
            w("End with a last look at the room or the hotel at night"))
        "event" -> listOf(
            w("Start with the venue before or as it fills up"), h("Show the invitation, banner or sign"),
            p("Pan across the decorations", true), c("Get close-ups of the flowers, cake or details"),
            h("Capture guests arriving and greeting"), h("Film the star of the celebration", true),
            h("Capture the main moment: toast, blowing candles or entrance", true), c("Catch laughs and happy faces", true),
            p("Show the food table"), h("Film a performance, game or dance", true),
            h("Record a short message from a guest", true), w("End with a group shot or the closing moment", true))
        "ootd" -> listOf(
            w("Start with a full-body shot of your outfit", true), t("Tilt from your shoes up to your face", true),
            h("Do a slow turn to show the back", true), c("Close-up of the top: fabric and details"),
            c("Close-up of the bottom"), c("Show your shoes", true), c("Show your bag and accessories", true),
            h("Fix your hair or put on the last piece"), h("Walk towards the camera", true),
            h("Walk away and look back"), h("Strike your favorite pose", true),
            w("End with a smile or a wave", true))
        "self" -> listOf(
            h("Say hello and tell us what today is about", true), w("Show where you are"),
            h("Film your morning or getting ready"), c("Show the things you are bringing"),
            h("Capture yourself on the way"), p("Show your surroundings"),
            h("Film the main thing you are doing today", true), c("Get a close-up of a small detail you enjoy"),
            h("Tell us your favorite moment so far", true), h("Film something that made you laugh", true),
            w("Capture a calm moment"), h("End by saying goodbye to your viewers", true))
        else -> {
            val x = name.trim().ifEmpty { "your experience" }
            listOf(
                w("Start with a wide shot that introduces $x", true), p("Pan across the surroundings"),
                t("Show the main subject from top to bottom", true), c("Move closer to the most interesting part", true),
                c("Capture a small detail"), h("Film the action as it happens", true),
                h("Show the people involved"), h("Capture a surprising or funny moment", true),
                w("Film it again from another spot"), h("Record your reaction", true),
                w("End with a wide shot to close the story"))
        }
    }

    /** Montage: many quick shots. Highlights: fewer, longer shots of the key moments. */
    fun plan(format: String, targetSecs: Int, category: String, name: String = "", cut: Int = 0): List<PlannedShot> {
        val highlights = format == "highlights"
        val target = targetSecs.coerceIn(10, 600)
        // cut -1 to -4 picks a rhythm: L is a long shot (about 6 s), S a 2 s one
        val rhythm = listOf("LSSL", "LS", "SSL", "LSSSL")[(-cut - 1).coerceIn(0, 3)]
        val average: Float = (rhythm.length * 6 - rhythm.count { it == 'S' } * 4).toFloat() / rhythm.length
        val count = if (highlights && cut < 0) Math.round(target / average).coerceIn(4, 60) else if (highlights && cut > 0) Math.round(target.toFloat() / cut).coerceIn(3, 60) else if (highlights) Math.round(target / 6f).coerceIn(3, 18) else Math.round(target / 3f).coerceIn(4, 30)
        val all = shots(category, name)
        val middle = all.subList(1, all.size - 1)
        val wanted = count - 2
        // (position in the story, time round) of every middle shot used
        val picks = ArrayList<Pair<Int, Int>>()
        var round = 0
        while (picks.size < wanted) {
            val left = wanted - picks.size
            val order = if (highlights) middle.indices.sortedBy { if (middle[it].key) 0 else 1 }
                        else if (left < middle.size) List(left) { ((it + 0.5) * middle.size / left).toInt() }
                        else middle.indices.toList()
            for (i in order.take(left)) picks.add(i to round)
            round++
        }
        picks.sortWith(compareBy({ it.first }, { it.second }))
        val seconds = if (highlights && cut > 0) cut.toDouble() else target.toDouble() / count
        fun planned(s: Shot, again: Int) =
            if (again == 0) PlannedShot(s.text, s.move, seconds)
            else PlannedShot(AGAIN[(again - 1) % AGAIN.size] + s.text, Move.values()[(s.move.ordinal + again) % Move.values().size], seconds)
        val story = listOf(planned(all.first(), 0)) + picks.map { planned(middle[it.first], it.second) } + planned(all.last(), 0)
        if (!highlights || cut >= 0) return story
        // the rhythm repeats; the video always closes on a long shot
        fun isShort(i: Int) = i != story.lastIndex && rhythm[i % rhythm.length] == 'S'
        val shorts = story.indices.count { isShort(it) }
        val long = (target - shorts * 2.0) / (story.size - shorts)
        return story.mapIndexed { i, s -> PlannedShot(s.text, s.move, if (isShort(i)) 2.0 else long) }
    }
}
