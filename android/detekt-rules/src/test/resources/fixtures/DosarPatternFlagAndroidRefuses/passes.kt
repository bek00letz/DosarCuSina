package fixture

import com.ar.dosarcusina.core.text.UnicodePattern
import java.util.regex.Pattern

// Unicode's reading through the one compiler, and flags every platform accepts.
val digits: Pattern = UnicodePattern.compile("\\d+", caseInsensitive = true)
val lines: Pattern = Pattern.compile("^x$", Pattern.MULTILINE or Pattern.CASE_INSENSITIVE)
val named: Regex = Regex("(?<Unit>km)")
