package com.shomer.store.core

/** The readable part of a release's text: its "- " lines are what's new, any other sentence tells what the app is. */
data class ReleaseNotes(val changes: List<String>, val about: String) {
    companion object {
        private val VERSION = Regex("""^.{1,60} \(versionCode \d+\)\.?$""")
        private val SKIP = Regex("""(?i)^(license|licence|source|source code|sha-?256|what['’]s new|signed|apk)\b.*""")
        private val LINK = Regex("""[:,(]?\s*https?://\S+""")

        fun parse(body: String): ReleaseNotes {
            val changes = mutableListOf<String>()
            val about = mutableListOf<String>()
            for (raw in body.lineSequence()) {
                val line = raw.trim().replace("**", "").replace("`", "").trimStart('#').trim()
                if (line.isEmpty()) continue
                val bullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")
                if (!bullet && (VERSION.matches(line) || SKIP.matches(line))) continue
                val text = line.substring(if (bullet) 2 else 0).replace(LINK, "").trim()
                if (text.isEmpty()) continue
                if (bullet) changes += text else about += text
            }
            return ReleaseNotes(changes, about.joinToString("\n"))
        }
    }
}
