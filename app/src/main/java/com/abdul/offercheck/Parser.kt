package com.abdul.offercheck

data class Offer(val pay: Double, val miles: Double, val mins: Double, val stops: Int, val note: String? = null)

object Parser {
    private val HEAD = Regex(
        """(\d+)\s?stops?\s?\(\s*(\d+(?:\.\d+)?)\s?m[il1]\s?\)(.{0,30})""", RegexOption.IGNORE_CASE
    )
    private val TOKEN = Regex("""(?:\$|(?<![A-Za-z])S)\s?(\d(?:[\d.\s]*\d)?)""")

    // DoorDash always prints cents. OCR sometimes drops the "." ($710 for $7.10) or cuts the cents ($1 for $14.85).
    // 1 to 2 digits with no "." is a bonus pill or a cut-off read, so it is rejected and the caller retries.
    private fun payOf(tok: String): Double? {
        val s = tok.replace(" ", "").trimEnd('.')
        if (s.contains('.')) return s.toDoubleOrNull()
        return if (s.length >= 3) (s.dropLast(2) + "." + s.takeLast(2)).toDoubleOrNull() else null
    }

    fun parse(raw: String): Offer? {
        val t = raw.replace(",", "").replace("\n", " ")
        val head = HEAD.find(t)
        // Pay sits right before the "N stops (X mi)" header, so only look there. Map pills ("+$1") are elsewhere.
        val pay: Double? = if (head != null) {
            TOKEN.findAll(t.substring(maxOf(0, head.range.first - 60), head.range.first))
                .mapNotNull { payOf(it.groupValues[1]) }.lastOrNull()
        } else {
            Regex("""[S$]\s?(\d[\d.]*)\s*incl""", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.let { payOf(it) }
                ?: TOKEN.findAll(t).map { it.groupValues[1] }.firstOrNull { it.contains('.') }?.let { payOf(it) }
        }
        val stops: Int
        val miles: Double?
        val tail: String
        if (head != null) {
            stops = head.groupValues[1].toIntOrNull() ?: 1
            miles = head.groupValues[2].toDoubleOrNull()
            tail = head.groupValues[3]
        } else {
            stops = 1
            miles = Regex("""\((\d+(?:\.\d+)?)\s?mi\)""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
                ?: Regex("""(\d{1,2}(?:\.\d+)?)\s?mi\b""").find(t)?.groupValues?.get(1)?.toDoubleOrNull()
            tail = t
        }
        val hr = Regex("""(\d+)\s?h(?:ou)?rs?""", RegexOption.IGNORE_CASE).find(tail)?.groupValues?.get(1)?.toDoubleOrNull()
        val mn = Regex("""(\d+)\s?min""", RegexOption.IGNORE_CASE).find(tail)?.groupValues?.get(1)?.toDoubleOrNull()
        if (pay == null || miles == null || (hr == null && mn == null)) return null
        val mins = (hr ?: 0.0) * 60 + (mn ?: 0.0)
        if (pay < 1.0 || pay > 400.0 || miles <= 0 || mins <= 0) return null

        val notes = ArrayList<String>()
        var mi: Double = miles
        // OCR sometimes drops the decimal point (7.4 read as 74). Impossible speed gives it away.
        if (mi >= 10 && mi / (mins / 60.0) > 70 && (mi / 10.0) / (mins / 60.0) <= 70) {
            notes.add("Miles read as %.0f, using %.1f".format(mi, mi / 10.0))
            mi /= 10.0
        }
        if (Regex("""\+\s?\$\s?\d{1,3}\.\d{2}""").containsMatchIn(t)) {
            notes.add("Add-on: extra pay, miles and time only")
        }
        return Offer(pay, mi, mins, stops, if (notes.isEmpty()) null else notes.joinToString("\n"))
    }
}
