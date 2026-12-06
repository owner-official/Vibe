package com.example.data

import com.example.data.local.SubscribedArtistEntity
import com.example.data.remote.BotBypassAudioResolver
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import kotlin.math.min

enum class SuggestionKind {
    RECENT_SEARCH,
    PERSONALIZED_TRACK,
    PERSONALIZED_ARTIST,
    CATALOG
}

data class SearchSuggestionItem(
    val text: String,
    val subtitle: String = "",
    val kind: SuggestionKind = SuggestionKind.CATALOG
)

/**
 * Lightweight on-device taste profile constructed dynamically from the user's
 * listening history, liked songs, offline downloads, followed artists, and search history.
 * Used to personalize search rankings, autocomplete suggestions, and idle search discovery
 * without any external tracking or view-count sorting.
 */
data class SearchTasteProfile(
    val likedTrackIds: Set<String> = emptySet(),
    val likedTrackKeys: Set<String> = emptySet(),
    val downloadedTrackIds: Set<String> = emptySet(),
    val downloadedTrackKeys: Set<String> = emptySet(),
    val historyTrackRecency: Map<String, Double> = emptyMap(),
    val artistAffinity: Map<String, Double> = emptyMap(),
    val subscribedArtistIds: Set<String> = emptySet(),
    val favoriteGenres: Map<String, Double> = emptyMap(),
    val topFavoriteArtists: List<String> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val personalLibraryTracks: List<Track> = emptyList()
) {
    val hasPersonalData: Boolean
        get() = artistAffinity.isNotEmpty() || likedTrackIds.isNotEmpty() || historyTrackRecency.isNotEmpty()
}

data class RankedSearchResult(
    val tracks: List<Track>,
    val personalizedTrackIds: Set<String>
)

object SearchPersonalizer {

    private val coreBracketStripRegex = Regex("""[\(\[\{][^)\]\}]*[\)\]\}]""")

    private val unwantedVariantTerms = listOf(
        "nightcore", "slowed", "reverb", "sped up", "speed up", "8d", "karaoke",
        "ringtone", "tribute", "chipmunk", "bass boosted", "jukebox", "nonstop",
        "mashup", "whatsapp status", "instrumental", "cover", "lofi", "lo-fi",
        "remix", "piano version", "bossa nova", "kidz bop", "ao vivo", "live", "unplugged"
    )

    private val harshSpamTerms = setOf(
        "nightcore", "karaoke", "ringtone", "chipmunk", "tribute", "8d",
        "jukebox", "nonstop", "piano version", "kidz bop", "whatsapp status"
    )

    fun normalizeText(text: String): String {
        return text.lowercase()
            .replace("'", "")
            .replace("’", "")
            .replace("&", " and ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
    }

    /**
     * Space-collapsed Hinglish/Asian phonetic key so minor spelling differences like
     * "sidhu moosewala" vs "sidhu moose wala", "ar rahman" vs "a r rahman",
     * "arjit" vs "arijit", "keshariya" vs "kesariya", or "shreya ghosal" vs "shreya ghoshal" match accurately.
     */
    fun phoneticCollapse(text: String): String {
        val norm = normalizeText(text).replace(" ", "")
        if (norm.isBlank()) return ""
        return norm
            .replace("sh", "s")
            .replace("kh", "k")
            .replace("gh", "g")
            .replace("bh", "b")
            .replace("dh", "d")
            .replace("th", "t")
            .replace("ph", "f")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("aa", "a")
            .replace(Regex("([a-z])\\1+"), "$1")
    }

    fun normalizeTrackKey(title: String, artistName: String): String {
        val t = normalizeText(BotBypassAudioResolver.cleanMusicTitle(title).replace(coreBracketStripRegex, " "))
        val a = primaryArtistKey(artistName)
        return if (t.isNotBlank() && a.isNotBlank()) "$t|$a" else t
    }

    fun primaryArtistKey(rawArtist: String): String {
        val cleaned = BotBypassAudioResolver.cleanArtistName(rawArtist)
            .split(",", "&", " feat", " ft.", " x ", "·", "•")
            .firstOrNull()
            .orEmpty()
        return normalizeText(cleaned)
    }

    fun buildTasteProfile(
        listenHistory: List<Track>,
        likedTracks: List<Track>,
        downloadedTracks: List<Track>,
        subscribedArtists: List<SubscribedArtistEntity>,
        localAudioTracks: List<Track>,
        searchHistory: List<String>
    ): SearchTasteProfile {
        val likedIds = likedTracks.map { it.id }.toSet()
        val likedKeys = likedTracks.map { normalizeTrackKey(it.title, it.artistName) }.filter { it.isNotBlank() }.toSet()
        val downloadedIds = downloadedTracks.map { it.id }.toSet()
        val downloadedKeys = downloadedTracks.map { normalizeTrackKey(it.title, it.artistName) }.filter { it.isNotBlank() }.toSet()

        val historyRecency = HashMap<String, Double>()
        val artistScores = HashMap<String, Double>()
        val artistDisplayNames = HashMap<String, String>()
        val genreScores = HashMap<String, Double>()

        fun addArtistWeight(rawName: String, weight: Double) {
            val cleaned = BotBypassAudioResolver.cleanArtistName(rawName)
                .split(",", "&", " feat", " ft.", " x ", "·", "•")
                .firstOrNull()
                ?.trim()
                .orEmpty()
            val key = normalizeText(cleaned)
            if (key.length < 2 || key == "unknown artist" || key == "various artists" || key == "local artist") return
            artistScores[key] = (artistScores[key] ?: 0.0) + weight
            artistDisplayNames.putIfAbsent(key, cleaned)
        }

        fun addGenreWeight(rawGenre: String, weight: Double) {
            val norm = normalizeText(rawGenre)
            if (norm.length < 3 || norm == "music" || norm == "single" || norm == "unknown") return
            genreScores[norm] = (genreScores[norm] ?: 0.0) + weight
        }

        // Followed / subscribed artists get highest affinity signal
        val subIds = HashSet<String>()
        subscribedArtists.forEach { sub ->
            subIds.add(sub.artistId)
            addArtistWeight(sub.name, 4.5)
        }

        // Liked songs strongly reflect personal taste
        likedTracks.forEachIndexed { idx, track ->
            val recencyDecay = 1.0 - (idx.coerceAtMost(40) * 0.012)
            addArtistWeight(track.artistName, 3.0 * recencyDecay)
            addGenreWeight(track.genre, 2.0 * recencyDecay)
        }

        // Offline downloaded songs are high-intent favorites
        downloadedTracks.forEach { track ->
            addArtistWeight(track.artistName, 2.6)
            addGenreWeight(track.genre, 1.5)
        }

        // Listening history weighted smoothly by recency
        listenHistory.forEachIndexed { idx, track ->
            val recencyWeight = (1.0 / (1.0 + idx * 0.14)).coerceAtLeast(0.15)
            val key = normalizeTrackKey(track.title, track.artistName)
            if (key.isNotBlank()) {
                historyRecency[key] = maxOf(historyRecency[key] ?: 0.0, recencyWeight)
            }
            historyRecency[track.id] = maxOf(historyRecency[track.id] ?: 0.0, recencyWeight)
            addArtistWeight(track.artistName, 2.2 * recencyWeight)
            addGenreWeight(track.genre, 1.2 * recencyWeight)
        }

        val topArtists = artistScores.entries
            .sortedByDescending { it.value }
            .mapNotNull { artistDisplayNames[it.key] }
            .distinctBy { it.lowercase() }
            .take(8)

        // Personal library tracks that can be surfaced immediately when matching a user's query
        val libraryPool = LinkedHashMap<String, Track>()
        (likedTracks + downloadedTracks + listenHistory.take(40) + localAudioTracks).forEach { track ->
            val key = normalizeTrackKey(track.title, track.artistName).ifBlank { track.id }
            libraryPool.putIfAbsent(key, track)
        }

        return SearchTasteProfile(
            likedTrackIds = likedIds,
            likedTrackKeys = likedKeys,
            downloadedTrackIds = downloadedIds,
            downloadedTrackKeys = downloadedKeys,
            historyTrackRecency = historyRecency,
            artistAffinity = artistScores,
            subscribedArtistIds = subIds,
            favoriteGenres = genreScores,
            topFavoriteArtists = topArtists,
            recentSearches = searchHistory.take(15),
            personalLibraryTracks = libraryPool.values.toList()
        )
    }

    /**
     * Generates instant zero-latency local personalized suggestions while typing,
     * before network autocomplete even returns.
     */
    fun buildInstantLocalSuggestions(
        query: String,
        profile: SearchTasteProfile
    ): List<SearchSuggestionItem> {
        val qNorm = normalizeText(query)
        if (qNorm.length < 2) return emptyList()

        val out = ArrayList<SearchSuggestionItem>()
        val seen = HashSet<String>()

        // 1. Matching recent searches
        profile.recentSearches.forEach { recent ->
            val rNorm = normalizeText(recent)
            if (rNorm.contains(qNorm) && seen.add(rNorm)) {
                out.add(SearchSuggestionItem(text = recent, subtitle = "Recent search", kind = SuggestionKind.RECENT_SEARCH))
            }
        }

        // 2. Matching favorite artists from listening history / follows
        profile.topFavoriteArtists.forEach { artist ->
            val aNorm = normalizeText(artist)
            if ((aNorm.startsWith(qNorm) || aNorm.contains(qNorm) || fuzzySimilarity(qNorm, aNorm) >= 0.72) && seen.add(aNorm)) {
                out.add(SearchSuggestionItem(text = artist, subtitle = "Artist you listen to", kind = SuggestionKind.PERSONALIZED_ARTIST))
            }
        }

        // 3. Matching tracks from liked / downloaded / listen history
        profile.personalLibraryTracks.forEach { track ->
            if (out.size >= 6) return@forEach
            val cleanTitle = BotBypassAudioResolver.cleanMusicTitle(track.title)
            val tNorm = normalizeText(cleanTitle)
            val aNorm = normalizeText(track.artistName)
            if (tNorm.startsWith(qNorm) || tNorm.contains(qNorm) || "$tNorm $aNorm".contains(qNorm)) {
                val label = if (cleanTitle.length <= 28 && track.artistName.isNotBlank() && track.artistName != "Unknown Artist") {
                    "$cleanTitle ${track.artistName}"
                } else {
                    cleanTitle
                }
                val labelKey = normalizeText(label)
                if (seen.add(labelKey)) {
                    val isLiked = track.id in profile.likedTrackIds
                    out.add(
                        SearchSuggestionItem(
                            text = label,
                            subtitle = if (isLiked) "In your Liked songs" else "Played recently",
                            kind = SuggestionKind.PERSONALIZED_TRACK
                        )
                    )
                }
            }
        }

        return out.take(5)
    }

    /**
     * Merges instant personalized local suggestions with live catalog suggestions,
     * boosting catalog items that involve the user's favorite artists.
     */
    fun mergeSuggestions(
        query: String,
        localItems: List<SearchSuggestionItem>,
        remoteStrings: List<String>,
        profile: SearchTasteProfile
    ): List<SearchSuggestionItem> {
        val seen = HashSet<String>()
        val result = ArrayList<SearchSuggestionItem>()

        // Keep top 3 personalized/recent matches first
        localItems.take(3).forEach { item ->
            if (seen.add(normalizeText(item.text))) {
                result.add(item)
            }
        }

        // Rank remote catalog suggestions: favorite artist mentions rise first, then exact prefix match
        val qNorm = normalizeText(query)
        val rankedRemote = remoteStrings
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .sortedByDescending { text ->
                val norm = normalizeText(text)
                var s = 0.0
                if (norm.startsWith(qNorm)) s += 30.0
                val artistBoost = profile.artistAffinity.entries.maxOfOrNull { (artistKey, weight) ->
                    if (artistKey.length >= 3 && norm.contains(artistKey)) weight.coerceAtMost(8.0) * 6.0 else 0.0
                } ?: 0.0
                s + artistBoost
            }

        rankedRemote.forEach { text ->
            val norm = normalizeText(text)
            if (seen.add(norm)) {
                val matchesFavArtist = profile.artistAffinity.keys.any { it.length >= 3 && norm.contains(it) }
                result.add(
                    SearchSuggestionItem(
                        text = text,
                        subtitle = if (matchesFavArtist) "Matches your taste" else "",
                        kind = if (matchesFavArtist) SuggestionKind.PERSONALIZED_ARTIST else SuggestionKind.CATALOG
                    )
                )
            }
        }

        // Fill remaining slots with any extra local matches
        localItems.drop(3).forEach { item ->
            if (result.size < 10 && seen.add(normalizeText(item.text))) {
                result.add(item)
            }
        }

        return result.take(9)
    }

    /**
     * Returns personal library tracks that genuinely match the query so they can be merged
     * with catalog candidates before deduplication and ranking.
     */
    fun matchingPersonalTracks(query: String, profile: SearchTasteProfile): List<Track> {
        val qNorm = normalizeText(query)
        val qTokens = qNorm.split(" ").filter { it.length >= 2 }
        if (qNorm.length < 2) return emptyList()

        return profile.personalLibraryTracks.filter { track ->
            val tNorm = normalizeText(BotBypassAudioResolver.cleanMusicTitle(track.title))
            val aNorm = normalizeText(BotBypassAudioResolver.cleanArtistName(track.artistName))
            val combined = "$tNorm $aNorm"
            if (tNorm.contains(qNorm) || aNorm.contains(qNorm) || combined.contains(qNorm)) {
                true
            } else if (qTokens.isNotEmpty()) {
                val tokens = combined.split(" ").filter { it.length >= 2 }.toSet()
                val matched = qTokens.count { qt ->
                    tokens.any { it == qt || (qt.length >= 3 && it.startsWith(qt)) || fuzzySimilarity(qt, it) >= 0.80 }
                }
                matched == qTokens.size
            } else {
                false
            }
        }.take(6)
    }

    /**
     * Relevance-First + Personalized Track Ranking (ZERO max-to-low view sorting!).
     *
     * Priority order:
     * 1. Query text relevance (exact title, combined title+artist, prefix, token coverage, typo tolerance)
     * 2. Personalization boost for matching tracks (liked, downloaded, played recently, favorite artists, favorite genres)
     * 3. Studio version cleanliness (penalize slowed/reverb/karaoke/covers unless explicitly requested)
     * 4. Gentle natural catalog order tie-breaker (max +24 pts, NEVER view-count descending sort!)
     */
    fun rankTracks(
        tracks: List<Track>,
        query: String,
        tasteProfile: SearchTasteProfile,
        nativeRankById: Map<String, Int> = emptyMap(),
        artistQueryMatchedIds: Set<String> = emptySet(),
        topResultIds: Set<String> = emptySet()
    ): RankedSearchResult {
        val qNorm = normalizeText(query)
        val qCollapsed = qNorm.replace(" ", "")
        val qPhonetic = phoneticCollapse(query)
        val qTokens = qNorm.split(" ").filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }
        val userAskedVariants = unwantedVariantTerms.filter { qNorm.contains(it.replace("-", " ")) }
        val personalizedIds = HashSet<String>()

        val scored = tracks.map { track ->
            val rawLower = track.title.lowercase()
            val cleanedTitle = BotBypassAudioResolver.cleanMusicTitle(track.title)
            val coreTitle = normalizeText(cleanedTitle.replace(coreBracketStripRegex, " ").ifBlank { cleanedTitle })
            val fullTitleNorm = normalizeText(cleanedTitle)
            val artistNorm = normalizeText(BotBypassAudioResolver.cleanArtistName(track.artistName))
            val trackPrimaryArtist = primaryArtistKey(track.artistName)
            val genreNormForMatch = normalizeText(track.genre)
            val combinedText = "$coreTitle $artistNorm"
            val combinedFull = "$fullTitleNorm $artistNorm"
            val combinedReverse = "$artistNorm $coreTitle"

            // Include BOTH bracket-stripped AND full-title tokens (e.g. "From Stree 2", "From Brahmastra")
            // plus album/movie genre metadata so movie & regional queries NEVER get penalized!
            val titleTokens = (coreTitle.split(" ") + fullTitleNorm.split(" "))
                .filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }.toSet()
            val artistTokens = artistNorm.split(" ").filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }.toSet()
            val extraTokens = genreNormForMatch.split(" ").filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }.toSet()
            val allTokens = titleTokens + artistTokens + extraTokens

            val coreCollapsed = coreTitle.replace(" ", "")
            val fullCollapsed = fullTitleNorm.replace(" ", "")
            val artistCollapsed = artistNorm.replace(" ", "")
            val titlePhonetic = phoneticCollapse(coreTitle)
            val artistPhonetic = phoneticCollapse(artistNorm)
            val combinedPhonetic = phoneticCollapse(combinedFull)

            var relevanceScore = 0.0

            // --- 1. Exact, Prefix, Space-Collapsed & Phonetic Relevance (DOMINANT) ---
            val exactTitleMatch = coreTitle == qNorm || fullTitleNorm == qNorm ||
                (qCollapsed.length >= 3 && (coreCollapsed == qCollapsed || fullCollapsed == qCollapsed))
            val exactCombinedMatch = combinedText == qNorm || combinedFull == qNorm || combinedReverse == qNorm ||
                (qCollapsed.length >= 4 && ("$coreCollapsed$artistCollapsed" == qCollapsed || "$artistCollapsed$coreCollapsed" == qCollapsed))
            val phoneticTitleExact = qPhonetic.length >= 4 &&
                (titlePhonetic == qPhonetic || combinedPhonetic == qPhonetic)

            when {
                exactTitleMatch -> relevanceScore += 320.0
                exactCombinedMatch -> relevanceScore += 295.0
                phoneticTitleExact -> relevanceScore += 250.0
                coreTitle.startsWith(qNorm) && qNorm.length >= 2 -> relevanceScore += 210.0
                fullTitleNorm.startsWith(qNorm) && qNorm.length >= 2 -> relevanceScore += 190.0
                hasWordBoundaryMatch(coreTitle, qNorm) -> relevanceScore += 165.0
                hasWordBoundaryMatch(fullTitleNorm, qNorm) -> relevanceScore += 150.0
                coreTitle.contains(qNorm) -> relevanceScore += 125.0
                fullTitleNorm.contains(qNorm) -> relevanceScore += 110.0
                qCollapsed.length >= 4 && (fullCollapsed.contains(qCollapsed) || "$fullCollapsed$artistCollapsed".contains(qCollapsed)) ->
                    relevanceScore += 125.0
                qPhonetic.length >= 4 && (titlePhonetic.contains(qPhonetic) || combinedPhonetic.contains(qPhonetic)) ->
                    relevanceScore += 105.0
            }

            // Direct Artist Name Query Match (handles "Sidhu Moosewala", "AR Rahman", "Arijit Singh", etc.)
            val isDirectArtistQuery = artistNorm == qNorm ||
                trackPrimaryArtist == qNorm ||
                (qCollapsed.length >= 3 && artistCollapsed == qCollapsed) ||
                (qPhonetic.length >= 4 && artistPhonetic == qPhonetic) ||
                (qNorm.length >= 3 && (artistNorm.startsWith(qNorm) || trackPrimaryArtist.startsWith(qNorm)))
            when {
                artistNorm == qNorm || trackPrimaryArtist == qNorm ||
                    (qCollapsed.length >= 3 && artistCollapsed == qCollapsed) -> relevanceScore += 220.0
                qPhonetic.length >= 4 && artistPhonetic == qPhonetic -> relevanceScore += 195.0
                qNorm.length >= 3 && (artistNorm.startsWith(qNorm) || trackPrimaryArtist.startsWith(qNorm)) -> relevanceScore += 160.0
                artistNorm.contains(qNorm) && qNorm.length >= 3 -> relevanceScore += 100.0
                qPhonetic.length >= 4 && artistPhonetic.contains(qPhonetic) -> relevanceScore += 85.0
            }

            // Fuzzy title similarity (handles typos like "kesrya", "blidning lights", "shreya ghosal")
            if (!exactTitleMatch && qNorm.length >= 4) {
                val titleSim = fuzzySimilarity(qNorm, coreTitle)
                val combinedSim = fuzzySimilarity(qNorm, combinedText)
                val phoneticSim = if (qPhonetic.length >= 4) fuzzySimilarity(qPhonetic, titlePhonetic) else 0.0
                val bestSim = maxOf(titleSim, combinedSim, phoneticSim)
                if (bestSim >= 0.62) {
                    relevanceScore += bestSim * 130.0
                }
            }

            // --- 2. Multi-Word Token Coverage (Handles "song artist", "song movie", & Hinglish cleanly!) ---
            var tokenMatchRatio = 0.0
            var titleTokenRatio = 0.0
            if (qTokens.isNotEmpty()) {
                var matchedAll = 0.0
                var matchedTitle = 0.0
                for (qt in qTokens) {
                    val qtPhon = phoneticCollapse(qt)
                    val exactInTitle = titleTokens.any { it == qt }
                    val prefixInTitle = !exactInTitle && qt.length >= 3 && titleTokens.any { it.startsWith(qt) }
                    val fuzzyInTitle = !exactInTitle && !prefixInTitle && qt.length >= 4 &&
                        titleTokens.any { fuzzySimilarity(qt, it) >= 0.76 || (qtPhon.length >= 3 && phoneticCollapse(it) == qtPhon) }

                    val exactInAll = allTokens.any { it == qt }
                    val prefixInAll = !exactInAll && qt.length >= 3 && allTokens.any { it.startsWith(qt) }
                    val fuzzyInAll = !exactInAll && !prefixInAll && qt.length >= 4 &&
                        allTokens.any { fuzzySimilarity(qt, it) >= 0.76 || (qtPhon.length >= 3 && phoneticCollapse(it) == qtPhon) }

                    matchedTitle += when {
                        exactInTitle -> 1.0
                        prefixInTitle -> 0.85
                        fuzzyInTitle -> 0.72
                        else -> 0.0
                    }
                    matchedAll += when {
                        exactInAll -> 1.0
                        prefixInAll -> 0.85
                        fuzzyInAll -> 0.72
                        else -> 0.0
                    }
                }
                tokenMatchRatio = matchedAll / qTokens.size
                titleTokenRatio = matchedTitle / qTokens.size

                relevanceScore += tokenMatchRatio * 150.0
                relevanceScore += titleTokenRatio * 75.0
                if (tokenMatchRatio >= 0.98) {
                    relevanceScore += 75.0 // Full query match bonus!
                } else if (
                    tokenMatchRatio < 0.35 &&
                    !isDirectArtistQuery &&
                    track.id !in artistQueryMatchedIds &&
                    track.id !in topResultIds &&
                    (nativeRankById[track.id] ?: 99) > 2
                ) {
                    relevanceScore -= 115.0 // Prevent unrelated catalog noise while preserving lyric/cross-script YTM top hits
                }
            }

            // Favor cleaner concise titles over bloated mashup/compilation titles when query is short
            if (exactTitleMatch) {
                relevanceScore += 20.0
            } else if (coreTitle.length > qNorm.length + 38 && titleTokenRatio < 0.8 && track.id !in topResultIds) {
                relevanceScore -= 22.0
            }

            // --- 3. Personalization Boost (ONLY on relevant query matches!) ---
            val nativeRank = nativeRankById[track.id] ?: 30
            val isYtmTopResult = track.id in topResultIds
            val isHarshSpam = harshSpamTerms.any { term ->
                val normTerm = term.replace("-", " ")
                normTerm !in userAskedVariants && (rawLower.contains(term) || fullTitleNorm.contains(normTerm))
            }

            val isRelevantMatch = exactTitleMatch ||
                exactCombinedMatch ||
                phoneticTitleExact ||
                isDirectArtistQuery ||
                tokenMatchRatio >= 0.50 ||
                track.id in artistQueryMatchedIds ||
                (!isHarshSpam && (isYtmTopResult || nativeRank <= 2))

            var personalBoost = 0.0
            if (isRelevantMatch && tasteProfile.hasPersonalData) {
                val trackKey = normalizeTrackKey(track.title, track.artistName)

                // Exact track in user's Liked or Downloaded library
                if (track.id in tasteProfile.likedTrackIds || trackKey in tasteProfile.likedTrackKeys) {
                    personalBoost += 82.0
                }
                if (track.id in tasteProfile.downloadedTrackIds || trackKey in tasteProfile.downloadedTrackKeys) {
                    personalBoost += 52.0
                }

                // Track user recently listened to
                val historyWeight = maxOf(
                    tasteProfile.historyTrackRecency[track.id] ?: 0.0,
                    tasteProfile.historyTrackRecency[trackKey] ?: 0.0
                )
                if (historyWeight > 0.0) {
                    personalBoost += 26.0 + (historyWeight * 36.0)
                }

                // Artist affinity (user follows, likes, or listens to this artist!)
                val artistWeight = maxOf(
                    tasteProfile.artistAffinity[trackPrimaryArtist] ?: 0.0,
                    tasteProfile.artistAffinity[artistNorm] ?: 0.0
                )
                if (track.artistId.isNotBlank() && track.artistId in tasteProfile.subscribedArtistIds) {
                    personalBoost += 65.0
                } else if (artistWeight > 0.0) {
                    personalBoost += (artistWeight * 16.0).coerceAtMost(88.0)
                }

                // Genre / album taste match
                val genreNorm = normalizeText(track.genre)
                val genreWeight = tasteProfile.favoriteGenres[genreNorm] ?: 0.0
                if (genreWeight > 0.0) {
                    personalBoost += (genreWeight * 10.0).coerceAtMost(32.0)
                }

                if (personalBoost >= 30.0) {
                    personalizedIds.add(track.id)
                }
            }

            // --- 4. Studio Track Cleanliness (No Slowed/Karaoke/Cover Noise) ---
            var qualityScore = 0.0
            for (term in unwantedVariantTerms) {
                val normTerm = term.replace("-", " ")
                if (normTerm !in userAskedVariants && (rawLower.contains(term) || fullTitleNorm.contains(normTerm))) {
                    qualityScore -= if (term in harshSpamTerms) 135.0 else 65.0
                }
            }
            when {
                track.durationSeconds in 100..660 -> qualityScore += 18.0
                track.durationSeconds > 660 -> qualityScore -= 20.0
                track.durationSeconds in 1..99 -> qualityScore -= 60.0
            }
            if (!track.artworkUrl.isNullOrBlank()) qualityScore += 8.0

            // --- 5. YouTube Music Semantic Top-Result & Native Rank Trust (NO View-Count Sorting!) ---
            val topResultTrust = if (isYtmTopResult && !isHarshSpam) 125.0 else 0.0
            val nativeTrust = when {
                isHarshSpam -> 0.0
                nativeRank == 0 -> 64.0
                nativeRank == 1 -> 52.0
                nativeRank == 2 -> 42.0
                nativeRank in 3..7 -> (34.0 - (nativeRank - 2) * 5.0).coerceAtLeast(8.0)
                else -> (10.0 - (nativeRank - 7) * 0.6).coerceAtLeast(0.0)
            }

            val totalScore = relevanceScore + personalBoost + qualityScore + topResultTrust + nativeTrust
            Triple(track, totalScore, isRelevantMatch)
        }

        val sorted = scored.sortedByDescending { it.second }
        val relevant = sorted.filter { it.third }.map { it.first }
        val rest = sorted.filterNot { it.third }.map { it.first }
        return RankedSearchResult(
            tracks = relevant + rest,
            personalizedTrackIds = personalizedIds
        )
    }

    fun rankArtists(
        artists: List<Artist>,
        query: String,
        tasteProfile: SearchTasteProfile
    ): List<Artist> {
        val qNorm = normalizeText(query)
        return artists.sortedByDescending { artist ->
            val nameNorm = normalizeText(artist.name)
            var score = 0.0
            when {
                nameNorm == qNorm -> score += 200.0
                nameNorm.startsWith(qNorm) -> score += 130.0
                nameNorm.contains(qNorm) -> score += 75.0
                qNorm.length >= 4 -> {
                    val sim = fuzzySimilarity(qNorm, nameNorm)
                    if (sim >= 0.65) score += sim * 95.0
                }
            }
            // Personalization: followed or listened artists matching query rise cleanly
            if (score > 0.0) {
                if (artist.id in tasteProfile.subscribedArtistIds) score += 75.0
                val affinity = tasteProfile.artistAffinity[nameNorm] ?: 0.0
                if (affinity > 0.0) score += (affinity * 14.0).coerceAtMost(70.0)
            }
            if (!artist.avatarUrl.isNullOrBlank()) score += 16.0
            if (artist.isVerified) score += 10.0
            score
        }
    }

    fun rankPlaylists(
        playlists: List<RemotePlaylist>,
        query: String,
        tasteProfile: SearchTasteProfile
    ): List<RemotePlaylist> {
        val qNorm = normalizeText(query)
        return playlists.sortedByDescending { pl ->
            val nameNorm = normalizeText(pl.name)
            val creatorNorm = normalizeText(pl.creatorName)
            var score = 0.0
            when {
                nameNorm == qNorm -> score += 180.0
                nameNorm.startsWith(qNorm) -> score += 120.0
                nameNorm.contains(qNorm) -> score += 75.0
                creatorNorm.contains(qNorm) -> score += 60.0
            }
            if (score > 0.0) {
                val creatorAffinity = tasteProfile.artistAffinity[creatorNorm] ?: 0.0
                if (creatorAffinity > 0.0) score += (creatorAffinity * 12.0).coerceAtMost(55.0)
            }
            if (pl.isAlbum) score += 12.0
            if (!pl.artworkUrl.isNullOrBlank()) score += 14.0
            if (pl.trackCount > 0) score += 6.0
            score
        }
    }

    private fun hasWordBoundaryMatch(haystack: String, needle: String): Boolean {
        if (needle.isBlank()) return false
        return haystack == needle ||
            haystack.startsWith("$needle ") ||
            haystack.endsWith(" $needle") ||
            haystack.contains(" $needle ")
    }

    /**
     * Fast Dice bigram + edit-distance hybrid similarity in 0.0..1.0 for typo-tolerant search.
     */
    private fun fuzzySimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0

        val bigramsA = HashMap<String, Int>(a.length)
        for (i in 0 until a.length - 1) {
            val bg = a.substring(i, i + 2)
            bigramsA[bg] = (bigramsA[bg] ?: 0) + 1
        }
        var overlap = 0
        for (i in 0 until b.length - 1) {
            val bg = b.substring(i, i + 2)
            val count = bigramsA[bg] ?: 0
            if (count > 0) {
                overlap++
                bigramsA[bg] = count - 1
            }
        }
        val dice = (2.0 * overlap) / ((a.length - 1) + (b.length - 1))
        if (a.length <= 24 && b.length <= 24) {
            val dist = levenshteinDistance(a, b)
            val maxLen = maxOf(a.length, b.length)
            val editSim = 1.0 - (dist.toDouble() / maxLen)
            return maxOf(dice, editSim)
        }
        return dice
    }

    private fun levenshteinDistance(s: String, t: String): Int {
        val m = s.length
        val n = t.length
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            val sc = s[i - 1]
            for (j in 1..n) {
                val cost = if (sc == t[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }
}
