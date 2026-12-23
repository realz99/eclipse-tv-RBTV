package com.nuvio.tv.livetv.rbtv

import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * RBTV+ (com.rblive.app) live games: the same live-match feed the RBTV+ app reads, decoded here
 * without its ad SDK. The feed is protobuf; stream URLs are ROT47-obfuscated and resolved per
 * stream. Every stream is a direct HLS playlist, so playback never opens a web page or a popup.
 */
object RbtvLive {
    const val SOURCE_ID = "rbtv:live"
    const val SOURCE_NAME = "RBTV+"

    private const val DATA_API = "https://apis-data10.tcpwe138stya.ru"
    private const val UA = "rbapp/--dg-snd-app-324/3.0.324/android_34_14/Google_Pixel_7_arm64/UTC/en"
    private const val ORIGIN = "https://www.rbtv77.com"
    private const val REFERER = "https://teagan01bp.mvksstick9uq6cprotection.cfd/"
    private fun playbackHeaders(custom: Map<String, String>): Map<String, String> =
        mutableMapOf("User-Agent" to UA, "Origin" to ORIGIN, "Referer" to REFERER).apply {
            custom.forEach { (name, value) ->
                keys.firstOrNull { it.equals(name, ignoreCase = true) }?.let { remove(it) }
                put(name, value)
            }
        }

    /** PBSportType values the feed knows. */
    private val SPORT_TYPES = listOf(1, 2, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 90)

    data class RbtvGame(
        val matchId: Long,
        val sportType: Int,
        val leagueName: String,
        val leagueLogo: String?,
        val homeName: String?,
        val awayName: String?,
        val homeLogo: String?,
        val awayLogo: String?,
        val homeScore: Int?,
        val awayScore: Int?,
        val status: Int,
        val startMs: Long,
        val hasStream: Boolean,
        val pageUrl: String?,
    ) {
        val isLive: Boolean get() = status != 0 && status != 10000 && status !in 10001..10404
        val isFinished: Boolean get() = status == 10000
        val isUpcoming: Boolean get() = status == 0
        val sportLabel: String get() = sportName(sportType)
        val title: String get() = when {
            !homeName.isNullOrBlank() && !awayName.isNullOrBlank() -> "$homeName v $awayName"
            !homeName.isNullOrBlank() -> homeName.orEmpty()
            !awayName.isNullOrBlank() -> awayName.orEmpty()
            else -> leagueName.ifBlank { "RBTV+ game" }
        }
    }

    data class RbtvStream(
        val streamId: Long,
        val name: String,
        val siteType: Int,
        val url: String,
        val headers: Map<String, String>,
        val priority: Int,
        val matchId: Long = 0L,
    )

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(com.nuvio.tv.core.network.IPv4FirstDns())
            .addInterceptor(com.nuvio.tv.core.network.AdBlock.interceptor)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
    }

    private val versionLock = Mutex()
    @Volatile private var version: String = ""
    @Volatile private var versionAt: Long = 0L

    private fun getBytes(url: String): ByteArray {
        val req = Request.Builder().url(url)
            .header("user-agent", UA)
            .header("origin", ORIGIN)
            .header("referer", REFERER)
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body?.bytes() ?: throw IOException("empty answer")
        }
    }

    private suspend fun version(): String {
        val now = System.currentTimeMillis()
        if (version.isNotEmpty() && now - versionAt < 5 * 60_000L) return version
        return versionLock.withLock {
            if (version.isNotEmpty() && System.currentTimeMillis() - versionAt < 5 * 60_000L) return@withLock version
            val data = withContext(Dispatchers.IO) { responseData(getBytes("$DATA_API/api/common/bs/home?sportType=1")) }
            val v = parseSignature(data)[100].orEmpty()
            if (v.isNotEmpty()) {
                version = v
                versionAt = System.currentTimeMillis()
            }
            v
        }
    }

    /** Every live and upcoming game the feed lists, across all its sports. */
    suspend fun fetchLive(): List<RbtvGame> = coroutineScope {
        val v = version()
        val results = SPORT_TYPES.map { type ->
            async {
                runCatching {
                    val data = withContext(Dispatchers.IO) {
                        responseData(getBytes("$DATA_API/sfver$v/api/match/live?language=0&sportType=$type&stream=true"))
                    }
                    parseMatchLive(data)
                }.getOrNull()
            }
        }.awaitAll().filterNotNull()
        val withStreams = results.flatMap { it.second }.toSet()
        results.flatMap { it.first }
            .distinctBy { it.matchId }
            .map { it.copy(hasStream = it.hasStream || it.matchId in withStreams) }
            .sortedWith(compareBy<RbtvGame> { if (it.isLive) 0 else if (it.isUpcoming) 1 else 2 }.thenBy { it.startMs })
    }

    /** The playable streams of one game: match detail lists them, stream detail gives the URL. */
    suspend fun fetchStreams(game: RbtvGame): List<RbtvStream> {
        val v = version()
        val detail = withContext(Dispatchers.IO) {
            responseData(getBytes("$DATA_API/sfver$v/api/match/detail?matchId=${game.matchId}&language=0&sportType=${game.sportType}&stream=true"))
        }
        val listed = parseMatchDetail(detail)
        val country = java.util.Locale.getDefault().country.uppercase().ifBlank { "GB" }
        val continent = continentFor(country)
        return listed.mapNotNull { s ->
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    responseData(getBytes("$DATA_API/api/stream/detail?matchId=${game.matchId}&sportType=${game.sportType}&streamId=${s.streamId}&siteType=${s.siteType}&continent=$continent&country=$country&digit=snd"))
                }
                val resolved = parseStreamResp(raw) ?: return@runCatching null
                val url = decodeStreamUrl(resolved.url)
                if (url.isBlank()) null else resolved.copy(url = url, name = resolved.name.ifBlank { s.name })
            }.getOrNull()
        }.sortedWith(compareByDescending<RbtvStream> { it.priority }.thenBy { it.streamId })
    }

    fun toLiveChannel(game: RbtvGame, stream: RbtvStream, index: Int): LiveChannel {
        val label = stream.name.ifBlank { "Stream ${index + 1}" }
        return LiveChannel(
            key = "rbtv:${game.matchId}:${stream.streamId}",
            sourceId = SOURCE_ID,
            sourceName = SOURCE_NAME,
            name = "$SOURCE_NAME · $label",
            tvgId = null,
            tvgName = null,
            logo = game.leagueLogo,
            groupId = SOURCE_ID,
            group = SOURCE_NAME,
            number = 0,
            url = stream.url,
            headers = playbackHeaders(stream.headers),
        )
    }

    private fun continentFor(country: String): String = when (country.uppercase()) {
        "US", "CA", "MX" -> "NA"
        "BR", "AR", "CL", "CO", "PE", "UY", "EC", "VE", "BO", "PY" -> "SA"
        "AU", "NZ", "FJ", "PG" -> "AU"
        "ZA", "NG", "KE", "GH", "EG", "MA", "DZ", "TN", "ET", "TZ", "UG" -> "AF"
        "CN", "JP", "KR", "IN", "ID", "TH", "VN", "PH", "MY", "SG", "PK", "BD", "HK", "TW", "SA", "AE", "QA", "IL", "TR", "IR", "IQ" -> "AS"
        else -> "EU"
    }

    private fun sportName(sportType: Int): String = when (sportType) {
        1 -> "Football"
        2 -> "Basketball"
        3 -> "Tennis"
        4 -> "Baseball"
        6 -> "Cricket"
        7 -> "Moto"
        8 -> "Rugby"
        9 -> "Am. Football"
        10 -> "Aussie Rules"
        11 -> "Hockey"
        12 -> "Badminton"
        13 -> "Volleyball"
        14 -> "Fighting"
        15 -> "Cycling"
        16 -> "Handball"
        17 -> "Golf"
        18 -> "Darts"
        19 -> "Athletics"
        else -> "Other"
    }

    // ------------------------------------------------------------------ protobuf

    private class ProtoReader(private val data: ByteArray, private var pos: Int = 0, private val end: Int = data.size) {
        fun hasMore(): Boolean = pos < end
        fun readTag(): Int = readVarint().toInt()
        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 63) throw IllegalArgumentException("malformed varint")
            }
        }
        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            if (len < 0 || pos + len > end) throw IllegalArgumentException("malformed length")
            val out = data.copyOfRange(pos, pos + len)
            pos += len
            return out
        }
        fun readString(): String = readBytes().toString(Charsets.UTF_8)
        fun skip(wire: Int) {
            when (wire) {
                0 -> readVarint()
                1 -> pos += 8
                2 -> pos += readVarint().toInt()
                5 -> pos += 4
                else -> throw IllegalArgumentException("unsupported wire type $wire")
            }
        }
    }

    private fun responseData(bytes: ByteArray): ByteArray {
        val r = ProtoReader(bytes)
        var data = ByteArray(0)
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                10 -> if (tag and 7 == 2) data = r.readBytes() else r.skip(tag and 7)
                else -> r.skip(tag and 7)
            }
        }
        return data
    }

    private fun parseSignature(data: ByteArray): Map<Int, String> {
        val out = HashMap<Int, String>()
        val r = ProtoReader(data)
        while (r.hasMore()) {
            val tag = r.readTag()
            if (tag ushr 3 == 1 && tag and 7 == 2) {
                val e = ProtoReader(r.readBytes())
                var key = 0
                var value = ""
                while (e.hasMore()) {
                    val t = e.readTag()
                    when (t ushr 3) {
                        1 -> key = e.readVarint().toInt()
                        2 -> value = e.readString()
                        else -> e.skip(t and 7)
                    }
                }
                out[key] = value
            } else r.skip(tag and 7)
        }
        return out
    }

    private fun parseMatchLive(data: ByteArray): Pair<List<RbtvGame>, List<Long>> {
        val games = ArrayList<RbtvGame>()
        val streamMatchIds = ArrayList<Long>()
        val r = ProtoReader(data)
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                1 -> if (tag and 7 == 2) parseMatch(r.readBytes())?.let { games += it } else r.skip(tag and 7)
                2 -> if (tag and 7 == 2) parseStream(r.readBytes())?.let { if (it.matchId != 0L) streamMatchIds += it.matchId } else r.skip(tag and 7)
                else -> r.skip(tag and 7)
            }
        }
        return games to streamMatchIds
    }

    private fun parseMatch(data: ByteArray): RbtvGame? {
        val r = ProtoReader(data)
        var matchId = 0L
        var sportType = 0
        var startMs = 0L
        var status = 0
        var leagueName = ""
        var leagueLogo: String? = null
        var homeName: String? = null
        var awayName: String? = null
        var homeLogo: String? = null
        var awayLogo: String? = null
        var homeScore: Int? = null
        var awayScore: Int? = null
        var pageUrl: String? = null
        val contenders = ArrayList<Pair<String?, String?>>()
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                1 -> matchId = r.readVarint()
                2 -> sportType = r.readVarint().toInt()
                3 -> startMs = r.readVarint()
                4 -> status = r.readVarint().toInt()
                10 -> if (tag and 7 == 2) {
                    val l = parseLeague(r.readBytes())
                    leagueName = l.first
                    leagueLogo = l.second
                } else r.skip(tag and 7)
                19 -> r.readString()
                20 -> if (tag and 7 == 2) {
                    val c = parseContender(r.readBytes())
                    homeName = c.first
                    homeLogo = c.second
                } else r.skip(tag and 7)
                21 -> if (tag and 7 == 2) {
                    val c = parseContender(r.readBytes())
                    awayName = c.first
                    awayLogo = c.second
                } else r.skip(tag and 7)
                22 -> homeScore = r.readVarint().toInt()
                23 -> awayScore = r.readVarint().toInt()
                30 -> if (tag and 7 == 2) contenders += parseContender(r.readBytes()) else r.skip(tag and 7)
                85 -> pageUrl = r.readString()
                else -> r.skip(tag and 7)
            }
        }
        if (matchId == 0L) return null
        if (homeName.isNullOrBlank() && awayName.isNullOrBlank()) {
            val named = contenders.filter { !it.first.isNullOrBlank() }
            if (named.size >= 2) {
                homeName = named[0].first
                homeLogo = named[0].second
                awayName = named[1].first
                awayLogo = named[1].second
            } else if (named.size == 1) {
                homeName = named[0].first
                homeLogo = named[0].second
            }
        }
        return RbtvGame(
            matchId = matchId,
            sportType = sportType,
            leagueName = leagueName,
            leagueLogo = leagueLogo,
            homeName = homeName,
            awayName = awayName,
            homeLogo = homeLogo,
            awayLogo = awayLogo,
            homeScore = homeScore,
            awayScore = awayScore,
            status = status,
            startMs = startMs,
            hasStream = false,
            pageUrl = pageUrl,
        )
    }

    private fun parseLeague(data: ByteArray): Pair<String, String?> {
        val r = ProtoReader(data)
        var name = ""
        var logo: String? = null
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                3 -> if (tag and 7 == 2) {
                    val n = parseNameMap(r.readBytes())
                    if (n.first == 0 || name.isEmpty()) name = n.second
                } else r.skip(tag and 7)
                4 -> logo = r.readString()
                else -> r.skip(tag and 7)
            }
        }
        return name to logo
    }

    private fun parseContender(data: ByteArray): Pair<String?, String?> {
        val r = ProtoReader(data)
        var name: String? = null
        var logo: String? = null
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                2 -> name = r.readString()
                10 -> if (tag and 7 == 2) {
                    val t = parseTeam(r.readBytes())
                    if (name.isNullOrBlank()) name = t.first
                    logo = t.second
                } else r.skip(tag and 7)
                else -> r.skip(tag and 7)
            }
        }
        return name to logo
    }

    private fun parseTeam(data: ByteArray): Pair<String, String?> {
        val r = ProtoReader(data)
        var name = ""
        var logo: String? = null
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                3 -> if (tag and 7 == 2) {
                    val n = parseNameMap(r.readBytes())
                    if (n.first == 0 || name.isEmpty()) name = n.second
                } else r.skip(tag and 7)
                4 -> logo = r.readString()
                else -> r.skip(tag and 7)
            }
        }
        return name to logo
    }

    /** A map<int32, string> entry: 1 = language, 2 = name. */
    private fun parseNameMap(data: ByteArray): Pair<Int, String> {
        val r = ProtoReader(data)
        var key = 0
        var value = ""
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                1 -> key = r.readVarint().toInt()
                2 -> value = r.readString()
                else -> r.skip(tag and 7)
            }
        }
        return key to value
    }

    private fun parseMatchDetail(data: ByteArray): List<RbtvStream> {
        val out = ArrayList<RbtvStream>()
        val r = ProtoReader(data)
        while (r.hasMore()) {
            val tag = r.readTag()
            if (tag ushr 3 == 2 && tag and 7 == 2) parseStream(r.readBytes())?.let { out += it } else r.skip(tag and 7)
        }
        return out
    }

    private fun parseStreamResp(data: ByteArray): RbtvStream? {
        val r = ProtoReader(data)
        while (r.hasMore()) {
            val tag = r.readTag()
            if (tag ushr 3 == 2 && tag and 7 == 2) return parseStream(r.readBytes())
            r.skip(tag and 7)
        }
        return null
    }

    private fun parseStream(data: ByteArray): RbtvStream? {
        val r = ProtoReader(data)
        var streamId = 0L
        var name = ""
        var url = ""
        var siteType = 0
        var priority = 0
        var matchId = 0L
        val headers = LinkedHashMap<String, String>()
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                1 -> streamId = r.readVarint()
                3 -> name = r.readString()
                4 -> url = r.readString()
                8 -> priority = r.readVarint().toInt()
                9 -> siteType = r.readVarint().toInt()
                20 -> if (tag and 7 == 2) {
                    val h = parseHeader(r.readBytes())
                    if (h.first.isNotEmpty()) headers[h.first] = h.second
                } else r.skip(tag and 7)
                50 -> matchId = r.readVarint()
                else -> r.skip(tag and 7)
            }
        }
        if (streamId == 0L && url.isEmpty() && matchId == 0L) return null
        return RbtvStream(streamId = streamId, name = name, siteType = siteType, url = url, headers = headers, priority = priority, matchId = matchId)
    }

    private fun parseHeader(data: ByteArray): Pair<String, String> {
        val r = ProtoReader(data)
        var key = ""
        var value = ""
        while (r.hasMore()) {
            val tag = r.readTag()
            when (tag ushr 3) {
                1 -> key = r.readString()
                2 -> value = r.readString()
                else -> r.skip(tag and 7)
            }
        }
        return key to value
    }

    // ------------------------------------------------------------------ stream URL

    /** The feed's stream URLs are ROT47 with an 8-character prefix. */
    fun decodeStreamUrl(raw: String): String {
        if (raw.length <= 8) return ""
        return rot47(raw).substring(8)
    }

    private fun rot47(s: String): String = buildString(s.length) {
        for (ch in s) {
            val c = ch.code
            append(if (c in 33..126) (((c + 14) % 94) + 33).toChar() else ch)
        }
    }
}
