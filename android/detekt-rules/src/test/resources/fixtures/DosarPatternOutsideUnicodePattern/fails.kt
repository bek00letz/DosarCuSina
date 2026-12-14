package fixture

import java.util.regex.Pattern

// Each reads ASCII in the tests and Unicode on a phone.
val spaces: Regex = Regex("\\s+")
val words: Regex = Regex("\\w+", RegexOption.IGNORE_CASE)
val digits: Regex = "\\d+".toRegex()
val qualified: Regex = kotlin.text.Regex("\\b")
val pattern: Pattern = Pattern.compile("\\d")
