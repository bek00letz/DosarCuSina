package fixture

import java.util.regex.Pattern

// Flags the JVM accepts and Android refuses: the tests pass and the app stops on a phone.
val digits: Pattern = Pattern.compile("\\d+", Pattern.UNICODE_CHARACTER_CLASS)
val composed: Pattern = Pattern.compile("ș", Pattern.CANON_EQ)
val inline: Regex = Regex("(?iU)\\w+")
