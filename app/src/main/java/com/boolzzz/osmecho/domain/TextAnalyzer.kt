package com.boolzzz.osmecho.domain

data class AnalyzedWord(
    val lemma: String,
    val frequency: Int,
    val firstContextSentence: String,
    val firstLineIndex: Int
)

data class ClickableToken(
    val displayText: String,
    val lemma: String? // null if punctuation/number/whitespace
)

object TextAnalyzer {

    private val wordRegex = Regex("[A-Za-z]+(?:'[A-Za-z]+)?")
    private val tokenSplitRegex = Regex("([A-Za-z]+(?:'[A-Za-z]+)?)|([^A-Za-z]+)")

    // Core high-frequency function words & filler words filtered from pre-study lists
    private val stopWords = setOf(
        "a", "an", "the", "and", "or", "but", "if", "then", "else", "when", "while", "where",
        "as", "at", "by", "for", "from", "in", "into", "of", "off", "on", "onto", "out", "over",
        "to", "up", "down", "with", "about", "after", "before", "between", "under", "again",
        "i", "me", "my", "mine", "myself", "you", "your", "yours", "yourself", "he", "him", "his",
        "himself", "she", "her", "hers", "herself", "it", "its", "itself", "we", "us", "our",
        "ours", "ourselves", "they", "them", "their", "theirs", "themselves",
        "this", "that", "these", "those", "who", "whom", "whose", "which", "what",
        "am", "is", "are", "was", "were", "be", "been", "being",
        "have", "has", "had", "having", "do", "does", "did", "doing", "done",
        "will", "would", "shall", "should", "can", "could", "may", "might", "must",
        "not", "no", "nor", "so", "too", "very", "just", "only", "also", "than", "then",
        "here", "there", "now", "how", "why", "all", "any", "both", "each", "few", "more",
        "most", "other", "some", "such", "own", "same", "one", "two", "three", "first",
        "yes", "yeah", "yep", "nope", "ok", "okay", "oh", "uh", "um", "hmm", "hey", "hi", "hello",
        "gonna", "wanna", "gotta", "kinda", "sorta", "don", "doesn", "didn", "won", "wouldn",
        "can", "couldn", "shouldn", "isn", "aren", "wasn", "weren", "haven", "hasn", "hadn",
        "ve", "re", "ll", "m", "s", "t", "d"
    )

    private val irregularLemmas = mapOf(
        // Irregular verbs
        "am" to "be", "is" to "be", "are" to "be", "was" to "be", "were" to "be", "been" to "be",
        "arose" to "arise", "arisen" to "arise",
        "awoke" to "awake", "awoken" to "awake",
        "bore" to "bear", "borne" to "bear", "born" to "bear",
        "beat" to "beat", "beaten" to "beat",
        "became" to "become",
        "began" to "begin", "begun" to "begin",
        "bent" to "bend",
        "bet" to "bet",
        "bit" to "bite", "bitten" to "bite",
        "bled" to "bleed",
        "blew" to "blow", "blown" to "blow",
        "broke" to "break", "broken" to "break",
        "brought" to "bring",
        "built" to "build",
        "burnt" to "burn",
        "bought" to "buy",
        "caught" to "catch",
        "chose" to "choose", "chosen" to "choose",
        "came" to "come",
        "crept" to "creep",
        "dealt" to "deal",
        "dug" to "dig",
        "did" to "do", "done" to "do",
        "drew" to "draw", "drawn" to "draw",
        "dreamt" to "dream",
        "drank" to "drink", "drunk" to "drink",
        "drove" to "drive", "driven" to "drive",
        "ate" to "eat", "eaten" to "eat",
        "fell" to "fall", "fallen" to "fall",
        "fed" to "feed",
        "felt" to "feel",
        "fought" to "fight",
        "found" to "find",
        "fled" to "flee",
        "flew" to "fly", "flown" to "fly",
        "forbade" to "forbid", "forbidden" to "forbid",
        "forgot" to "forget", "forgotten" to "forget",
        "forgave" to "forgive", "forgiven" to "forgive",
        "froze" to "freeze", "frozen" to "freeze",
        "got" to "get", "gotten" to "get",
        "gave" to "give", "given" to "give",
        "went" to "go", "gone" to "go",
        "grew" to "grow", "grown" to "grow",
        "hung" to "hang",
        "had" to "have", "has" to "have",
        "heard" to "hear",
        "hid" to "hide", "hidden" to "hide",
        "held" to "hold",
        "kept" to "keep",
        "knelt" to "kneel",
        "knew" to "know", "known" to "know",
        "laid" to "lay",
        "led" to "lead",
        "leapt" to "leap",
        "learnt" to "learn",
        "left" to "leave",
        "lent" to "lend",
        "lay" to "lie", "lain" to "lie",
        "lit" to "light",
        "lost" to "lose",
        "made" to "make",
        "meant" to "mean",
        "met" to "meet",
        "paid" to "pay",
        "proven" to "prove",
        "rode" to "ride", "ridden" to "ride",
        "rang" to "ring", "rung" to "ring",
        "rose" to "rise", "risen" to "rise",
        "ran" to "run",
        "said" to "say",
        "saw" to "see", "seen" to "see",
        "sought" to "seek",
        "sold" to "sell",
        "sent" to "send",
        "shook" to "shake", "shaken" to "shake",
        "shone" to "shine",
        "shot" to "shoot",
        "shown" to "show",
        "shrank" to "shrink", "shrunk" to "shrink",
        "sang" to "sing", "sung" to "sing",
        "sank" to "sink", "sunk" to "sink",
        "sat" to "sit",
        "slept" to "sleep",
        "slid" to "slide",
        "spoke" to "speak", "spoken" to "speak",
        "spent" to "spend",
        "spun" to "spin",
        "spat" to "spit",
        "spoilt" to "spoil",
        "sprang" to "spring", "sprung" to "spring",
        "stood" to "stand",
        "stole" to "steal", "stolen" to "steal",
        "stuck" to "stick",
        "stung" to "sting",
        "stank" to "stink", "stunk" to "stink",
        "struck" to "strike",
        "swore" to "swear", "sworn" to "swear",
        "swept" to "sweep",
        "swam" to "swim", "swum" to "swim",
        "swung" to "swing",
        "took" to "take", "taken" to "take",
        "taught" to "teach",
        "tore" to "tear", "torn" to "tear",
        "told" to "tell",
        "thought" to "think",
        "threw" to "throw", "thrown" to "throw",
        "understood" to "understand",
        "woke" to "wake", "woken" to "wake",
        "wore" to "wear", "worn" to "wear",
        "wove" to "weave", "woven" to "weave",
        "wept" to "weep",
        "won" to "win",
        "wound" to "wind",
        "wrote" to "write", "written" to "write",
        // Irregular nouns & adjectives
        "children" to "child",
        "men" to "man",
        "women" to "woman",
        "people" to "person",
        "feet" to "foot",
        "teeth" to "tooth",
        "mice" to "mouse",
        "geese" to "goose",
        "knives" to "knife",
        "wives" to "wife",
        "lives" to "life",
        "leaves" to "leaf",
        "shelves" to "shelf",
        "wolves" to "wolf",
        "halves" to "half",
        "phenomena" to "phenomenon",
        "criteria" to "criterion",
        "analyses" to "analysis",
        "crises" to "crisis",
        "theses" to "thesis",
        "better" to "good",
        "best" to "good",
        "worse" to "bad",
        "worst" to "bad",
        "further" to "far",
        "furthest" to "far"
    )

    private val keepSWords = setOf(
        "news", "series", "species", "physics", "politics", "ethics", "economics",
        "focus", "status", "virus", "bonus", "campus", "genius", "chaos", "bias",
        "basis", "crisis", "thesis", "analysis", "process", "progress", "success",
        "access", "address", "business", "fitness", "witness", "unless", "across",
        "always", "perhaps", "sometimes", "towards", "besides", "lens", "gas", "bus", "plus", "thus"
    )

    private val keepIngWords = setOf(
        "thing", "bring", "spring", "string", "king", "ring", "sing", "wing",
        "morning", "evening", "nothing", "something", "everything", "anything",
        "building", "meaning", "feeling", "ceiling", "darling", "sibling", "during"
    )

    fun lemmatize(rawWord: String): String {
        val cleaned = rawWord.lowercase()
            .removeSuffix("'s")
            .removeSuffix("’s")
            .substringBefore("'")
            .trim()

        if (cleaned.length <= 2) return cleaned
        irregularLemmas[cleaned]?.let { return it }
        if (cleaned in keepSWords || cleaned in keepIngWords) return cleaned

        // Regular suffix rules
        return when {
            cleaned.length > 4 && cleaned.endsWith("ies") -> cleaned.dropLast(3) + "y"
            cleaned.length > 4 && cleaned.endsWith("ied") -> cleaned.dropLast(3) + "y"
            cleaned.length > 5 && cleaned.endsWith("ves") -> cleaned.dropLast(3) + "f"
            cleaned.length > 5 && cleaned.endsWith("ing") -> {
                val stem = cleaned.dropLast(3)
                when {
                    stem.length >= 3 && stem[stem.length - 1] == stem[stem.length - 2] &&
                        stem.last() !in setOf('l', 's', 'z') -> stem.dropLast(1)
                    stem.endsWith("at") || stem.endsWith("iz") || stem.endsWith("iv") ||
                        stem.endsWith("mak") || stem.endsWith("tak") || stem.endsWith("com") ||
                        stem.endsWith("us") || stem.endsWith("hav") || stem.endsWith("lov") ||
                        stem.endsWith("mov") || stem.endsWith("liv") || stem.endsWith("writ") ||
                        stem.endsWith("creat") || stem.endsWith("chang") -> stem + "e"
                    else -> stem
                }
            }
            cleaned.length > 4 && cleaned.endsWith("ed") && !cleaned.endsWith("eed") -> {
                val stem = cleaned.dropLast(2)
                when {
                    stem.length >= 3 && stem[stem.length - 1] == stem[stem.length - 2] &&
                        stem.last() !in setOf('l', 's', 'z') -> stem.dropLast(1)
                    stem.endsWith("at") || stem.endsWith("iz") || stem.endsWith("iv") ||
                        stem.endsWith("us") || stem.endsWith("lov") || stem.endsWith("mov") ||
                        stem.endsWith("liv") || stem.endsWith("creat") || stem.endsWith("chang") ||
                        stem.endsWith("decid") || stem.endsWith("notic") || stem.endsWith("realiz") -> stem + "e"
                    else -> stem
                }
            }
            cleaned.length > 4 && (cleaned.endsWith("ches") || cleaned.endsWith("shes") ||
                cleaned.endsWith("xes") || cleaned.endsWith("zes") || cleaned.endsWith("sses")) -> {
                cleaned.dropLast(2)
            }
            cleaned.length > 3 && cleaned.endsWith("s") && !cleaned.endsWith("ss") &&
                !cleaned.endsWith("us") && !cleaned.endsWith("is") -> {
                cleaned.dropLast(1)
            }
            else -> cleaned
        }
    }

    fun isStopWord(lemma: String): Boolean {
        return lemma.length <= 2 || lemma in stopWords
    }

    private val excludedNames = """
        kamala harris obama walz pelosi ohio michigan pennsylvania florida georgia arizona nevada
        wisconsin virginia gaza palestine iran iraq vietnam afghanistan poland nato
        steve kaufmann vance trump biden elon musk john michael david james robert william richard thomas
        charles daniel matthew anthony mark paul andrew joshua kenneth kevin brian george edward ronald
        timothy jason jeffrey ryan jacob gary nicholas eric stephen jonathan larry justin scott brandon
        benjamin samuel frank gregory raymond alexander patrick jack dennis jerry mary patricia jennifer
        linda elizabeth barbara susan jessica sarah karen lisa nancy betty margaret sandra ashley emily
        donna michelle carol amanda melissa deborah stephanie rebecca sharon laura cynthia peter tom alice
        china chinese america american usa britain british england english uk europe european asia asian
        africa african russia russian japan japanese korea korean france french germany german spain spanish
        italy italian canada canadian australia australian india indian brazil mexico ukraine israel taiwan
        antarctica oceania beijing shanghai london paris tokyo washington california texas york berlin sydney
        singapore chicago boston seattle madrid rome youtube bilibili twitter tiktok douyin google apple
        microsoft amazon facebook instagram openai netflix monday tuesday wednesday thursday friday saturday
        sunday january february march april may june july august september october november december
    """.trim().split(Regex("\\s+")).toSet()

    fun analyzeSentences(sentences: List<String>, catalog: VocabTagCatalog): List<AnalyzedWord> {
        val capitals = mutableSetOf<String>()
        val lowercase = mutableSetOf<String>()
        val counts = LinkedHashMap<String, Int>()
        val firstContext = HashMap<String, Int>()

        for ((index, sentence) in sentences.withIndex()) {
            val matches = wordRegex.findAll(sentence)
            var previousEnd = 0
            for (m in matches) {
                val sentenceStart = previousEnd == 0 ||
                    (previousEnd until m.range.first).any { sentence[it] in ".!?。！？" }
                previousEnd = m.range.last + 1
                val raw = m.value
                // Skip contraction fragments like "don't" -> handled via stopWords
                val baseRaw = raw.lowercase()
                if (baseRaw.contains("'") && !baseRaw.endsWith("'s")) continue
                val lemma = lemmatize(raw)
                if (isStopWord(lemma) || baseRaw.removeSuffix("'s") in excludedNames || lemma in excludedNames) continue
                if (raw.first().isLowerCase()) {
                    lowercase += lemma
                } else if (!sentenceStart) {
                    capitals += lemma
                }
                counts[lemma] = (counts[lemma] ?: 0) + 1
                if (!firstContext.containsKey(lemma)) {
                    firstContext[lemma] = index
                }
            }
        }

        return counts.entries
            .filterNot { (lemma, _) ->
                lemma !in lowercase && (lemma in capitals || !catalog.isStandardDictionaryWord(lemma))
            }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { (lemma, freq) ->
                AnalyzedWord(
                    lemma = lemma,
                    frequency = freq,
                    firstContextSentence = sentences[firstContext.getValue(lemma)].trim(),
                    firstLineIndex = firstContext.getValue(lemma)
                )
            }
    }

    fun tokenizeLineForClickableWords(line: String): List<ClickableToken> {
        return tokenSplitRegex.findAll(line).map { match ->
            val wordPart = match.groups[1]?.value
            if (wordPart != null) {
                val lower = wordPart.lowercase()
                val base = lower.removeSuffix("'s")
                val lemma = when {
                    base in excludedNames -> base
                    lower.contains("'") && !lower.endsWith("'s") -> null
                    else -> lemmatize(wordPart).takeIf { it.length >= 2 }
                }
                ClickableToken(displayText = wordPart, lemma = lemma)
            } else {
                ClickableToken(displayText = match.value, lemma = null)
            }
        }.toList()
    }
}
