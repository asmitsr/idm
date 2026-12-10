package ai.antigem.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** [NumberedLines.strip] scans lines by hand: it must give exactly what the regex version gave. */
class NumberedLinesTest {
    /** The regex version it replaced. */
    private val line = Regex("^\\s*(\\d+)(?:→|\\t|\\| ?|:(?: |$))(.*)$")

    private fun reference(text: String): Pair<Int, String>? {
        val lines = text.trimEnd('\n').split('\n')
        if (lines.isEmpty() || lines.first().isBlank()) return null
        var first = -1
        var expected = -1
        val out = ArrayList<String>(lines.size)
        for (l in lines) {
            val m = line.find(l.trimEnd('\r')) ?: return null
            val n = m.groupValues[1].toIntOrNull() ?: return null
            if (first < 0) { first = n; expected = n }
            if (n != expected) return null
            expected++
            out.add(m.groupValues[2])
        }
        return first to out.joinToString("\n")
    }

    private val cases = listOf(
        "", "\n", "\n\n", "   ", "plain text", "1→a", "    12→a\n    13→\n    14→b", "1: x: 1\n2: y\n",
        "plain text\n2: y", "1: a\n3: b", "1\ta\n2\tb", "1| a\n2|b\n3|  c", "1:\n2: b", "1:x\n2: y", "1 a",
        "1→a\r\n2→b\r\n", "1→a\rb\n2→c", "1→a\r\r\n2→b", "1→a \n2→b", "1: \n2: b", "1→a\u0085b",
        "2147483647→a", "2147483648→a", "0000000012→a\n13→b", "\t 5→a\n\u000B6→b", "5→a\n\n7→b", "5→a\n6→b\n\n\n",
        " \n1→a", "1→a\n 2→ b \n3→\tc", "１→a", "1 → a", "1→", "1|", "-1→a", "1→a\n2",
    )

    @Test
    fun sameAsTheRegexVersion() {
        for (c in cases) assertEquals("case ${c.replace("\n", "\\n")}", reference(c), NumberedLines.strip(c))
    }

    @Test
    fun sameOnALongFile() {
        val file = (1..3000).joinToString("\n") { n -> "${n.toString().padStart(6)}→    val x$n = listOf($n, \"a|b:c\")" }
        assertEquals(reference(file), NumberedLines.strip(file))
        assertEquals(1, NumberedLines.strip(file)!!.first)
        val gap = file.replace("  1500→", "  1501→")
        assertEquals(null, NumberedLines.strip(gap))
    }
}
