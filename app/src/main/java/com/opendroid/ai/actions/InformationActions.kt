package com.opendroid.ai.actions

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import com.opendroid.ai.actions.base.Action
import com.opendroid.ai.actions.base.ActionResult
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InformationActions @Inject constructor() {

    fun getActions(): List<Action> = listOf(
        WebSearchAction(),
        GetWeatherAction(),
        GetNewsAction(),
        CalculateAction(),
        TranslateAction(),
        DefineWordAction(),
        ConvertUnitsAction(),
        CurrencyConvertAction(),
        CheckStockAction(),
        SummarizeUrlAction(),
        FactCheckAction()
    )

    private class WebSearchAction : Action {
        override val name: String = "WEB_SEARCH"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val query = params["query"] ?: return ActionResult(false, null, "query parameter is missing")
            val forceBrowser = params["openBrowser"]?.equals("true", ignoreCase = true) == true
            if (!forceBrowser) {
                val spoken = fetchInstantWebSummary(query)
                if (!spoken.isNullOrBlank()) {
                    return ActionResult(true, spoken, null)
                }
            }
            return try {
                val encQuery = URLEncoder.encode(query, "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$encQuery".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Opened Google search for '$query', Sir.", null)
            } catch (e: Exception) {
                Log.e("WebSearch", "Search failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't search right now. Try again?")
            }
        }

        private fun fetchInstantWebSummary(query: String): String? {
            // 1. DuckDuckGo Instant Answer API (concise, free JSON)
            try {
                val url = java.net.URL("https://api.duckduckgo.com/?q=${URLEncoder.encode(query, "UTF-8")}&format=json&no_html=1&skip_disambig=1")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 3000
                    readTimeout = 3000
                    setRequestProperty("User-Agent", "MatrixOne/1.0")
                }
                if (conn.responseCode in 200..299) {
                    val raw = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = org.json.JSONObject(raw)
                    val answer = json.optString("Answer", "").trim()
                    val abstractText = json.optString("AbstractText", "").trim()
                    val picked = when {
                        answer.isNotEmpty() -> answer
                        abstractText.isNotEmpty() -> trimToTwoSentences(abstractText)
                        else -> ""
                    }
                    if (picked.isNotEmpty()) return picked
                }
            } catch (_: Exception) {}

            // 2. Wikipedia quick summary fallback for factual topics
            try {
                val topicSlug = query.trim().replace(Regex("\\s+"), "_")
                val url = java.net.URL("https://en.wikipedia.org/api/rest_v1/page/summary/${URLEncoder.encode(topicSlug, "UTF-8")}")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 2500
                    setRequestProperty("User-Agent", "MatrixOne/1.0")
                }
                if (conn.responseCode in 200..299) {
                    val raw = conn.inputStream.bufferedReader().use { it.readText() }
                    val extract = org.json.JSONObject(raw).optString("extract", "").trim()
                    if (extract.isNotEmpty()) return trimToTwoSentences(extract)
                }
            } catch (_: Exception) {}
            return null
        }

        private fun trimToTwoSentences(text: String): String {
            val clean = text.replace(Regex("\\s+"), " ").trim()
            val sentences = clean.split(Regex("(?<=[.!?])\\s+"))
            val joined = sentences.take(2).joinToString(" ")
            return if (joined.length <= 280) joined else joined.take(277).trimEnd() + "..."
        }
    }

    private class GetWeatherAction : Action {
        override val name: String = "GET_WEATHER"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            var location = params["location"]?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals("current location", ignoreCase = true) && !it.equals("my location", ignoreCase = true) }
            val openBrowser = params["openBrowser"]?.equals("true", ignoreCase = true) == true

            // Try device GPS/Network location when permitted
            if (location == null) {
                try {
                    val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
                    val hasLocationPermission = context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
                        context.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

                    if (hasLocationPermission && locationManager != null) {
                        val lastLocation = locationManager.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
                            ?: locationManager.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)

                        if (lastLocation != null) {
                            try {
                                val geocoder = android.location.Geocoder(context, java.util.Locale.getDefault())
                                @Suppress("DEPRECATION")
                                val addresses = geocoder.getFromLocation(lastLocation.latitude, lastLocation.longitude, 1)
                                location = addresses?.firstOrNull()?.locality
                                    ?: addresses?.firstOrNull()?.subAdminArea
                                    ?: addresses?.firstOrNull()?.adminArea
                                    ?: "${lastLocation.latitude},${lastLocation.longitude}"
                            } catch (_: Exception) {
                                location = "${lastLocation.latitude},${lastLocation.longitude}"
                            }
                        }
                    }
                } catch (e: SecurityException) {
                    Log.w("GetWeather", "Location permission denied: ${e.message}")
                } catch (e: Exception) {
                    Log.w("GetWeather", "Location resolution failed: ${e.message}")
                }
            }

            // wttr.in auto-detects city via IP when the path segment is empty
            val targetSegment = if (location.isNullOrBlank()) "" else URLEncoder.encode(location, "UTF-8")
            val jsonWeather = fetchWttrJson(targetSegment, location)
            if (jsonWeather != null) {
                if (openBrowser) {
                    runCatching {
                        val q = URLEncoder.encode("weather in ${jsonWeather.area}", "UTF-8")
                        context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$q".toUri()).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                }
                return ActionResult(true, jsonWeather.spokenSummary, null)
            }

            // Quick plain-text fallback
            val fallbackText = try {
                val url = java.net.URL("https://wttr.in/$targetSegment?format=%C,+%t")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 3500
                    readTimeout = 3500
                }
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText().trim() }.takeIf { it.isNotBlank() }
                } else null
            } catch (_: Exception) {
                null
            }

            if (fallbackText != null) {
                val place = location ?: "your area"
                return ActionResult(true, "The weather in $place is $fallbackText, Sir.", null)
            }

            return ActionResult(false, null, "I couldn't fetch the weather right now, Sir. Please check your internet connection.")
        }

        private data class WeatherInfo(val area: String, val spokenSummary: String)

        private fun fetchWttrJson(targetSegment: String, explicitLocation: String?): WeatherInfo? {
            return try {
                val url = java.net.URL("https://wttr.in/$targetSegment?format=j1")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    setRequestProperty("User-Agent", "curl/8.0")
                }
                if (conn.responseCode !in 200..299) return null
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                val root = org.json.JSONObject(raw)
                val current = root.optJSONArray("current_condition")?.optJSONObject(0) ?: return null
                val tempC = current.optString("temp_C", "")
                val feelsC = current.optString("FeelsLikeC", "")
                val humidity = current.optString("humidity", "")
                val desc = current.optJSONArray("weatherDesc")
                    ?.optJSONObject(0)?.optString("value", "")?.trim().orEmpty()
                val detectedArea = root.optJSONArray("nearest_area")
                    ?.optJSONObject(0)
                    ?.optJSONArray("areaName")
                    ?.optJSONObject(0)
                    ?.optString("value", "")
                    ?.trim().orEmpty()
                val place = explicitLocation?.takeIf { !it.contains(',') } ?: detectedArea.ifEmpty { "your area" }
                if (tempC.isBlank()) return null

                val summary = buildString {
                    append("It is ${tempC}°C")
                    if (desc.isNotBlank()) append(" and ${desc.lowercase()}")
                    append(" in $place")
                    if (feelsC.isNotBlank() && feelsC != tempC) append(", feeling like ${feelsC}°C")
                    if (humidity.isNotBlank()) append(" with ${humidity}% humidity")
                    append(", Sir.")
                }
                WeatherInfo(place, summary)
            } catch (e: Exception) {
                Log.w("GetWeather", "wttr JSON parse failed: ${e.message}")
                null
            }
        }
    }

    private class GetNewsAction : Action {
        override val name: String = "GET_NEWS"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val topic = params["topic"] ?: "latest news"
            return try {
                val query = URLEncoder.encode("news $topic", "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://news.google.com/search?q=$query".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Here's the latest on '$topic'!", null)
            } catch (e: Exception) {
                Log.e("GetNews", "News failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't fetch the news right now.")
            }
        }
    }

    private class CalculateAction : Action {
        override val name: String = "CALCULATE"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val expression = params["expression"] ?: return ActionResult(false, null, "expression parameter is missing")
            return try {
                val result = ArithmeticParser(expression).evaluate()
                ActionResult(true, "$expression = $result", null)
            } catch (e: Exception) {
                // Fallback: Web search calculation
                val encExpr = URLEncoder.encode(expression, "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$encExpr".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(false, "Hmm, I couldn't calculate that directly. Let me Google it for you.", e.localizedMessage, true)
            }
        }

        /**
         * Recursive-descent evaluator for +, -, *, /, parentheses, unary signs and "N% of M".
         * Throws on anything else, including leftover input and results with no finite value,
         * so the caller falls back to search rather than reporting a wrong answer.
         *
         * A bare "%" is rejected on purpose: "200+10%" is 220 on a calculator and 200.1 in
         * arithmetic, and "10%3" could be modulo. Only "N% of M" has one meaning.
         */
        private class ArithmeticParser(private val input: String) {
            private var pos = 0
            private var depth = 0

            fun evaluate(): Double {
                val result = parseSum()
                require(peek() == null) { "Unexpected '${input[pos]}' at position $pos" }
                require(result.isFinite()) { "Result is not a finite number" }
                return result
            }

            private fun parseSum(): Double {
                var value = parseProduct()
                while (true) {
                    when (peek()) {
                        '+' -> { pos++; value += parseProduct() }
                        '-' -> { pos++; value -= parseProduct() }
                        else -> return value
                    }
                }
            }

            private fun parseProduct(): Double {
                var value = parseFactor()
                while (true) {
                    when (peek()) {
                        '*' -> { pos++; value *= parseFactor() }
                        '/' -> { pos++; value /= parseFactor() }
                        else -> return value
                    }
                }
            }

            private fun parseFactor(): Double {
                // Every recursive path passes through here, so this bounds the stack.
                require(++depth <= MAX_DEPTH) { "Expression is nested too deeply" }
                val value = when (peek()) {
                    '-' -> { pos++; -parseFactor() }
                    '+' -> { pos++; parseFactor() }
                    '(' -> {
                        pos++
                        val inner = parseSum()
                        require(peek() == ')') { "Missing closing parenthesis" }
                        pos++
                        inner
                    }
                    else -> parseNumber()
                }
                val result = if (peek() == '%') {
                    pos++
                    require(peek() != null && input.startsWith("of", pos, ignoreCase = true)) {
                        "'%' is only supported as 'N% of M'"
                    }
                    pos += 2
                    // Multiply first: 7 * 100 / 100 is exactly 7, 0.07 * 100 is not.
                    value * parseFactor() / 100
                } else {
                    value
                }
                depth--
                return result
            }

            private fun parseNumber(): Double {
                val match = NUMBER.matchAt(input, pos)
                    ?: throw IllegalArgumentException("Expected a number at position $pos")
                pos = match.range.last + 1
                return match.value.toDouble()
            }

            /** The next non-space character, consuming the spaces before it. */
            private fun peek(): Char? {
                while (pos < input.length && input[pos].isWhitespace()) pos++
                return input.getOrNull(pos)
            }

            private companion object {
                const val MAX_DEPTH = 64
                val NUMBER = Regex("""(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?""")
            }
        }
    }

    private class TranslateAction : Action {
        override val name: String = "TRANSLATE"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val text = params["text"] ?: return ActionResult(false, null, "text is missing")
            val from = params["from"] ?: "auto"
            val to = params["to"] ?: "en"
            return try {
                val encText = URLEncoder.encode(text, "UTF-8")
                val uri = "https://translate.google.com/?sl=$from&tl=$to&text=$encText&op=translate".toUri()
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Opening Google Translate for you!", null)
            } catch (e: Exception) {
                Log.e("Translate", "Translation failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't open the translator right now.")
            }
        }
    }

    private class DefineWordAction : Action {
        override val name: String = "DEFINE_WORD"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val word = params["word"] ?: return ActionResult(false, null, "word parameter is missing")
            // Fetch spoken definition first via Dictionary API before falling back to browser
            try {
                val url = java.net.URL("https://api.dictionaryapi.dev/api/v2/entries/en/${URLEncoder.encode(word.trim(), "UTF-8")}")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 2500
                }
                if (conn.responseCode in 200..299) {
                    val raw = conn.inputStream.bufferedReader().use { it.readText() }
                    val def = org.json.JSONArray(raw)
                        .optJSONObject(0)
                        ?.optJSONArray("meanings")?.optJSONObject(0)
                        ?.optJSONArray("definitions")?.optJSONObject(0)
                        ?.optString("definition", "")?.trim()
                    if (!def.isNullOrEmpty()) {
                        return ActionResult(true, "$word means: $def", null)
                    }
                }
            } catch (_: Exception) {}

            return try {
                val query = URLEncoder.encode("define $word", "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$query".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Opened definition for '$word', Sir.", null)
            } catch (e: Exception) {
                Log.e("DefineWord", "Definition failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't look that up right now.")
            }
        }
    }

    private class ConvertUnitsAction : Action {
        override val name: String = "CONVERT_UNITS"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val value = params["value"] ?: return ActionResult(false, null, "value is missing")
            val from = params["from"] ?: ""
            val to = params["to"] ?: ""
            return try {
                val query = URLEncoder.encode("convert $value $from to $to", "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$query".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Converting $value $from to $to for you!", null)
            } catch (e: Exception) {
                Log.e("ConvertUnits", "Conversion failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't convert those units right now.")
            }
        }
    }

    private class CurrencyConvertAction : Action {
        override val name: String = "CURRENCY_CONVERT"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val amount = params["amount"] ?: return ActionResult(false, null, "amount is missing")
            val from = params["from"] ?: ""
            val to = params["to"] ?: ""
            return try {
                val query = URLEncoder.encode("convert $amount $from to $to", "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$query".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Converting $amount $from to $to for you!", null)
            } catch (e: Exception) {
                Log.e("CurrencyConvert", "Currency failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't convert the currency right now.")
            }
        }
    }

    private class CheckStockAction : Action {
        override val name: String = "CHECK_STOCK"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val symbol = params["symbol"] ?: return ActionResult(false, null, "symbol is missing")
            return try {
                val query = URLEncoder.encode("stock $symbol", "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$query".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Here's the stock info for $symbol!", null)
            } catch (e: Exception) {
                Log.e("CheckStock", "Stock check failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't look up that stock right now.")
            }
        }
    }

    private class SummarizeUrlAction : Action {
        override val name: String = "SUMMARIZE_URL"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val urlStr = params["url"] ?: return ActionResult(false, null, "url is missing")
            try {
                val conn = (java.net.URL(urlStr).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 3500
                    readTimeout = 3500
                    setRequestProperty("User-Agent", "Mozilla/5.0 MatrixOne")
                }
                if (conn.responseCode in 200..299) {
                    val html = conn.inputStream.bufferedReader().use { it.readText().take(24_000) }
                    val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                    val plain = html
                        .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
                        .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    if (plain.isNotBlank()) {
                        val prefix = if (title.isNotBlank()) "$title: " else ""
                        val body = plain.take(260)
                        return ActionResult(true, "$prefix$body", null)
                    }
                }
            } catch (_: Exception) {}

            return try {
                val intent = Intent(Intent.ACTION_VIEW, urlStr.toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Opened that page for you, Sir.", null)
            } catch (e: Exception) {
                Log.e("SummarizeUrl", "URL failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't open that link right now.")
            }
        }
    }

    private class FactCheckAction : Action {
        override val name: String = "FACT_CHECK"
        override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
            val claim = params["claim"] ?: return ActionResult(false, null, "claim is missing")
            return try {
                val query = URLEncoder.encode("fact check $claim", "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, "https://www.google.com/search?q=$query".toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                ActionResult(true, "Let me check that for you!", null)
            } catch (e: Exception) {
                Log.e("FactCheck", "Fact check failed: ${e.localizedMessage}")
                ActionResult(false, null, "Couldn't check that right now.")
            }
        }
    }
}
