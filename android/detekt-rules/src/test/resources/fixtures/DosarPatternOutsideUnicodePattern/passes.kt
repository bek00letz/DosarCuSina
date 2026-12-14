package fixture

import com.ar.dosarcusina.core.text.UnicodePattern
import java.util.regex.Pattern

// Through the one compiler, which reads the same on the phone and in the tests.
val spaces: Regex = UnicodePattern.regex("\\s+")
val words: Regex = UnicodePattern.regex("\\w+", caseInsensitive = true)
val pattern: Pattern = UnicodePattern.compile("\\d")
val found: Boolean = spaces.containsMatchIn("a b")
