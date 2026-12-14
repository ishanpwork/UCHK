package com.uch.android.ime

import android.content.Context

data class EmojiEntry(val glyph: String, val tags: String)

data class EmojiCategory(val id: String, val title: String, val icon: String, val items: List<EmojiEntry>)

object EmojiCatalog {
    private fun cp(vararg points: Int): String =
        points.joinToString("") { String(Character.toChars(it)) }

    private fun range(start: Int, end: Int, tag: String): List<EmojiEntry> =
        (start..end).map { EmojiEntry(String(Character.toChars(it)), tag) }

    val categories: List<EmojiCategory> = listOf(
        EmojiCategory(
            id = "smileys",
            title = "Smileys",
            icon = cp(0x1F604),
            items = listOf(
                EmojiEntry(cp(0x1F600), "grin happy"),
                EmojiEntry(cp(0x1F603), "smile happy"),
                EmojiEntry(cp(0x1F604), "laugh happy"),
                EmojiEntry(cp(0x1F601), "grin beam"),
                EmojiEntry(cp(0x1F605), "sweat laugh"),
                EmojiEntry(cp(0x1F602), "lol joy cry laugh"),
                EmojiEntry(cp(0x1F923), "rofl laugh"),
                EmojiEntry(cp(0x1F60A), "blush smile"),
                EmojiEntry(cp(0x1F607), "angel halo"),
                EmojiEntry(cp(0x1F642), "smile"),
                EmojiEntry(cp(0x1F609), "wink"),
                EmojiEntry(cp(0x1F60D), "heart eyes love"),
                EmojiEntry(cp(0x1F970), "love hearts"),
                EmojiEntry(cp(0x1F618), "kiss heart"),
                EmojiEntry(cp(0x1F60B), "yum delicious"),
                EmojiEntry(cp(0x1F61C), "wink tongue"),
                EmojiEntry(cp(0x1F92A), "crazy goofy"),
                EmojiEntry(cp(0x1F914), "think hmm"),
                EmojiEntry(cp(0x1F928), "skeptical"),
                EmojiEntry(cp(0x1F610), "neutral"),
                EmojiEntry(cp(0x1F611), "blank"),
                EmojiEntry(cp(0x1F644), "eyeroll"),
                EmojiEntry(cp(0x1F60F), "smirk"),
                EmojiEntry(cp(0x1F60E), "cool sunglasses"),
                EmojiEntry(cp(0x1F929), "star eyes wow"),
                EmojiEntry(cp(0x1F973), "party celebrate"),
                EmojiEntry(cp(0x1F62D), "cry sad"),
                EmojiEntry(cp(0x1F622), "sad tear"),
                EmojiEntry(cp(0x1F624), "angry"),
                EmojiEntry(cp(0x1F621), "mad rage"),
                EmojiEntry(cp(0x1F631), "scream shocked"),
                EmojiEntry(cp(0x1F634), "sleep tired"),
                EmojiEntry(cp(0x1F92F), "mindblown"),
                EmojiEntry(cp(0x1F97A), "plead cute"),
                EmojiEntry(cp(0x1F605), "relief"),
                EmojiEntry(cp(0x1F917), "hug"),
            ) + range(0x1F645, 0x1F64F, "person gesture"),
        ),
        EmojiCategory(
            id = "gestures",
            title = "Hands & Hearts",
            icon = cp(0x1F44D),
            items = listOf(
                EmojiEntry(cp(0x1F44D), "thumbs up yes ok good"),
                EmojiEntry(cp(0x1F44E), "thumbs down no"),
                EmojiEntry(cp(0x1F44F), "clap bravo"),
                EmojiEntry(cp(0x1F64C), "celebrate hooray"),
                EmojiEntry(cp(0x1F64F), "please thank prayer namaste"),
                EmojiEntry(cp(0x1F91D), "handshake deal agree"),
                EmojiEntry(cp(0x1F44B), "wave hi hello bye"),
                EmojiEntry(cp(0x1F4AA), "muscle strong gym"),
                EmojiEntry(cp(0x270C, 0xFE0F), "peace victory"),
                EmojiEntry(cp(0x1F91E), "luck crossed"),
                EmojiEntry(cp(0x1F44C), "ok perfect"),
                EmojiEntry(cp(0x1F448), "left point"),
                EmojiEntry(cp(0x1F449), "right point"),
                EmojiEntry(cp(0x1F446), "up point"),
                EmojiEntry(cp(0x1F447), "down point"),
                EmojiEntry(cp(0x2764, 0xFE0F), "red heart love"),
                EmojiEntry(cp(0x1F9E1), "orange heart"),
                EmojiEntry(cp(0x1F49B), "yellow heart"),
                EmojiEntry(cp(0x1F49A), "green heart"),
                EmojiEntry(cp(0x1F499), "blue heart"),
                EmojiEntry(cp(0x1F49C), "purple heart"),
                EmojiEntry(cp(0x1F5A4), "black heart"),
                EmojiEntry(cp(0x1F4AF), "100 percent"),
                EmojiEntry(cp(0x1F525), "fire lit hot"),
                EmojiEntry(cp(0x2728), "sparkle magic"),
                EmojiEntry(cp(0x1F389), "party confetti"),
                EmojiEntry(cp(0x1F38A), "celebrate"),
                EmojiEntry(cp(0x1F680), "rocket launch fast"),
            ),
        ),
        EmojiCategory(
            id = "objects",
            title = "Work & Media",
            icon = cp(0x1F4F1),
            items = listOf(
                EmojiEntry(cp(0x1F4F1), "phone mobile android"),
                EmojiEntry(cp(0x1F4BB), "laptop computer"),
                EmojiEntry(cp(0x2328, 0xFE0F), "keyboard type"),
                EmojiEntry(cp(0x1F4CE), "paperclip attach"),
                EmojiEntry(cp(0x1F517), "link url"),
                EmojiEntry(cp(0x1F4CB), "clipboard paste"),
                EmojiEntry(cp(0x1F4C4), "document page pdf"),
                EmojiEntry(cp(0x1F4C1), "folder archive"),
                EmojiEntry(cp(0x1F4F7), "camera photo"),
                EmojiEntry(cp(0x1F3AC), "video movie"),
                EmojiEntry(cp(0x1F3B5), "music audio"),
                EmojiEntry(cp(0x1F512), "lock privacy secure"),
                EmojiEntry(cp(0x1F511), "key recovery"),
                EmojiEntry(cp(0x1F4E7), "email mail"),
                EmojiEntry(cp(0x1F4AC), "chat message"),
                EmojiEntry(cp(0x23F0), "alarm clock time"),
                EmojiEntry(cp(0x1F4C5), "calendar date"),
                EmojiEntry(cp(0x1F4B0), "money bag dollar"),
                EmojiEntry(cp(0x1F4B3), "credit card pay"),
                EmojiEntry(cp(0x2615), "coffee tea drink"),
                EmojiEntry(cp(0x1F355), "pizza food"),
                EmojiEntry(cp(0x1F3E0), "home house"),
                EmojiEntry(cp(0x2708, 0xFE0F), "plane travel"),
                EmojiEntry(cp(0x1F697), "car drive"),
            ),
        ),
        EmojiCategory(
            id = "symbols",
            title = "Symbols",
            icon = cp(0x2705),
            items = listOf(
                EmojiEntry(cp(0x2705), "check done yes"),
                EmojiEntry(cp(0x274C), "cross cancel no"),
                EmojiEntry(cp(0x26A0, 0xFE0F), "warning alert"),
                EmojiEntry(cp(0x2757), "exclamation important"),
                EmojiEntry(cp(0x2753), "question help"),
                EmojiEntry(cp(0x2B50), "star favorite"),
                EmojiEntry(cp(0x1F31F), "glow star"),
                EmojiEntry(cp(0x26A1), "lightning fast zap"),
                EmojiEntry(cp(0x27A1, 0xFE0F), "arrow right"),
                EmojiEntry(cp(0x2B05, 0xFE0F), "arrow left"),
                EmojiEntry(cp(0x2B06, 0xFE0F), "arrow up"),
                EmojiEntry(cp(0x2B07, 0xFE0F), "arrow down"),
                EmojiEntry(cp(0x1F504), "refresh sync"),
                EmojiEntry(cp(0x1F50D), "search zoom"),
                EmojiEntry(cp(0x1F4CC), "pin"),
                EmojiEntry("©", "copyright"),
                EmojiEntry("®", "registered"),
                EmojiEntry("™", "trademark"),
                EmojiEntry("°", "degree"),
                EmojiEntry("•", "bullet dot"),
                EmojiEntry("—", "em dash"),
                EmojiEntry("₹", "rupee currency"),
                EmojiEntry("€", "euro currency"),
                EmojiEntry("£", "pound currency"),
            ),
        ),
    )

    private const val PREF_RECENT = "ime_recent_emojis"

    fun loadRecent(context: Context): List<String> {
        val prefs = context.getSharedPreferences("uch_ime_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString(PREF_RECENT, null)
        if (raw.isNullOrBlank()) {
            return listOf(cp(0x1F602), cp(0x2764, 0xFE0F), cp(0x1F44D), cp(0x1F525), cp(0x1F64F), cp(0x1F60E), cp(0x2705), cp(0x1F389))
        }
        return raw.split(",").filter { it.isNotBlank() }
    }

    fun recordRecent(context: Context, glyph: String) {
        val current = loadRecent(context).toMutableList()
        current.remove(glyph)
        current.add(0, glyph)
        val trimmed = current.take(24)
        context.getSharedPreferences("uch_ime_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_RECENT, trimmed.joinToString(","))
            .apply()
    }

    fun search(query: String): List<EmojiEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return categories.flatMap { it.items }
            .filter { it.tags.contains(q) }
            .distinctBy { it.glyph }
    }
}
