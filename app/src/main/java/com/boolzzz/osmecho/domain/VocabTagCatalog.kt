package com.boolzzz.osmecho.domain

import android.content.Context

enum class ExamLevelFilter(val label: String, val flag: Char? = null) {
    ALL("全部"), IELTS("雅思", 'I'), CET6("六级", '6'), TEM8("专八", '8'), CET4("四级", '4'), BEYOND("超纲词")
}

class VocabTagCatalog(context: Context) {
    private val entries by lazy {
        context.assets.open("vocab_tags.tsv").bufferedReader().useLines { lines ->
            lines.associate { line -> line.substringBefore('\t') to line.substringAfter('\t').substringBefore('\t') }
        }
    }

    fun isBasic(lemma: String) = 'B' in entries[lemma.lowercase()].orEmpty()

    fun isStandardDictionaryWord(lemma: String) = entries.containsKey(lemma.lowercase())

    fun matchesExam(lemma: String, level: ExamLevelFilter): Boolean {
        val flags = entries[lemma.lowercase()].orEmpty()
        return when (level) {
            ExamLevelFilter.ALL -> true
            ExamLevelFilter.BEYOND -> flags.isEmpty()
            else -> level.flag!! in flags
        }
    }

    fun badges(lemma: String): List<String> = ExamLevelFilter.entries.filter {
        it.flag != null && matchesExam(lemma, it)
    }.map { it.label }
}
