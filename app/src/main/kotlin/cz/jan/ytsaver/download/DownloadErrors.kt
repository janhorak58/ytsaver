package cz.jan.ytsaver.download

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class FailureCategory {
    BOT_CHECK, AGE, PRIVATE, MEMBERS, GEO, UPCOMING, LIVE, UNAVAILABLE, UNSUPPORTED, NO_SPACE,
    OUTDATED, NETWORK, OTHER,
}

/** A classified failure: a short Czech [message] for the user and the raw [details]. */
data class DownloadFailure(val category: FailureCategory, val message: String, val details: String)

/** Maps yt-dlp and Android failures to Czech messages; the raw text is kept as details. */
object DownloadErrors {
    private const val MAX_LINE = 300
    private const val MAX_DETAILS = 4000

    /** Ordered: the first matching rule wins, so specific causes come before generic ones. */
    private val RULES: List<Triple<FailureCategory, String, Regex>> = listOf(
        rule(FailureCategory.AGE, "Video je omezené věkem", "confirm your age|age[- ]restricted|inappropriate for some users"),
        // Before NETWORK: a retry would only prolong YouTube's block of the IP address.
        rule(
            FailureCategory.BOT_CHECK, BLOCKED_MESSAGE,
            "not a bot|confirm you.re not a robot|HTTP Error 429|Too Many Requests|rate.?limited|" +
                "content isn.t available, try again later",
        ),
        rule(FailureCategory.PRIVATE, "Video je soukromé", "Private video|video is private"),
        rule(FailureCategory.MEMBERS, "Video je jen pro členy kanálu", "members[- ]only|Join this channel"),
        rule(FailureCategory.GEO, "Video není ve tvé zemi dostupné", "not available (in|from) your (country|location)|geo.?restrict"),
        rule(FailureCategory.UPCOMING, "Vysílání ještě nezačalo", "live event will begin|Premieres in|is_upcoming"),
        rule(FailureCategory.LIVE, LIVE_MESSAGE, "does not pass filter"),
        rule(FailureCategory.NO_SPACE, "Nedostatek místa v telefonu", "Errno 28|No space left|ENOSPC"),
        rule(FailureCategory.UNSUPPORTED, "Tento odkaz nelze stáhnout", "Unsupported URL|is not a valid URL"),
        rule(
            FailureCategory.UNAVAILABLE, "Video není dostupné",
            "Video unavailable|video is unavailable|video has been removed|account associated with this video has been terminated|HTTP Error 404",
        ),
        rule(
            FailureCategory.OUTDATED, "YouTube se změnil – aktualizuj yt-dlp",
            "Requested format is not available|Signature extraction failed|\\bnsig\\b|\\bn challenge|Unable to extract|" +
                "HTTP Error 403|yt-dlp -U|please report this issue",
        ),
        rule(
            FailureCategory.NETWORK, "Nejsi připojen k internetu nebo spojení vypadlo",
            "Unable to download webpage|Network is unreachable|Temporary failure in name resolution|" +
                "Failed to resolve|getaddrinfo|timed out|Connection (reset|refused|aborted)|No route to host|" +
                "Remote end closed|IncompleteRead|Giving up after|Unable to connect|Failed to establish|" +
                "HTTP Error 5\\d\\d|\\bSSL\\b",
        ),
    )

    const val LIVE_MESSAGE = "Živé přenosy nelze stáhnout – zkus to po skončení vysílání"
    const val BLOCKED_MESSAGE =
        "YouTube dočasně blokuje stahování z této sítě. Přepni Wi-Fi ↔ mobilní data, nebo to zkus asi za hodinu."

    fun classify(e: Throwable): DownloadFailure {
        val chain = generateSequence(e) { it.cause }.toList()
        val details = chain.joinToString("\n") { t -> t.message?.trim()?.ifEmpty { null } ?: t.javaClass.name }
            .take(MAX_DETAILS)
        if (chain.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException || it is SocketTimeoutException }) {
            return DownloadFailure(FailureCategory.NETWORK, "Nejsi připojen k internetu nebo spojení vypadlo", details)
        }
        val text = chain.mapNotNull { it.message }.joinToString("\n")
        RULES.firstOrNull { it.third.containsMatchIn(text) }?.let { (category, message) ->
            return DownloadFailure(category, message, details)
        }
        return DownloadFailure(FailureCategory.OTHER, rawLine(e), details)
    }

    /** The Czech message for known causes, else the most telling raw line. */
    fun userMessage(e: Throwable): String = classify(e).message

    /**
     * The last "ERROR:" line of the first non-blank message in the cause chain (prefix
     * trimmed), else its last non-blank line, else the class name; at most 300 characters.
     */
    fun rawLine(e: Throwable): String {
        val lines = generateSequence(e) { it.cause }
            .map { t -> t.message.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() } }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        val line = lines.lastOrNull { it.startsWith("ERROR:") } ?: lines.lastOrNull() ?: e.javaClass.simpleName
        return line.removePrefix("ERROR:").trim().take(MAX_LINE)
    }

    private fun rule(category: FailureCategory, message: String, pattern: String) =
        Triple(category, message, Regex(pattern, RegexOption.IGNORE_CASE))
}
