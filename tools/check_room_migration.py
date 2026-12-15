"""Run the SQL embedded in the Android sources against an in-memory v1 fixture."""
from pathlib import Path
import re
import sqlite3
import unittest


DB = Path(__file__).resolve().parents[1] / "app/src/main/java/com/boolzzz/osmecho/data/db"
STRING = r'("""[\s\S]*?"""|"[^"]*")'
MIGRATION = re.findall(r'db\.execSQL\(' + STRING + r'\)', (DB / "OsmechoDatabase.kt").read_text("utf8"))
QUERIES = {name: sql.strip('"') for sql, name in re.findall(
    r'@Query\(\s*' + STRING + r'\s*\)\s*(?:suspend )?fun (\w+)', (DB / "Daos.kt").read_text("utf8"))}


class RoomV2(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.row_factory = sqlite3.Row
        self.db.executescript("""
            PRAGMA foreign_keys=ON;
            CREATE TABLE videos(id INTEGER PRIMARY KEY, title TEXT, sourceUrl TEXT, sourcePlatform TEXT,
              mediaPath TEXT, isVideo INTEGER, thumbnailPath TEXT, durationMs INTEGER, createdAt INTEGER,
              lastPlayedPositionMs INTEGER, playCount INTEGER);
            CREATE TABLE subtitle_lines(id INTEGER PRIMARY KEY, videoId INTEGER REFERENCES videos ON DELETE CASCADE,
              indexInVideo INTEGER, startMs INTEGER, endMs INTEGER, textEn TEXT, textZh TEXT);
            CREATE TABLE words(lemma TEXT PRIMARY KEY, phonetic TEXT, shortDefEn TEXT, vocabStyleBlurbEn TEXT,
              usageNotesEn TEXT, meaningZh TEXT, sampleSentence TEXT, wordAudioPath TEXT,
              explanationAudioPath TEXT, status INTEGER, updatedAt INTEGER);
            CREATE TABLE video_words(videoId INTEGER REFERENCES videos ON DELETE CASCADE, lemma TEXT,
              frequency INTEGER, firstContextSentence TEXT, PRIMARY KEY(videoId, lemma));
            CREATE TABLE word_groups(id INTEGER PRIMARY KEY, name TEXT, description TEXT, createdAt INTEGER);
            CREATE TABLE group_word_cross_ref(groupId INTEGER REFERENCES word_groups ON DELETE CASCADE,
              lemma TEXT, addedAt INTEGER, PRIMARY KEY(groupId, lemma));
            INSERT INTO videos(id,title,createdAt,lastPlayedPositionMs) VALUES
              (1,'First',1,500),(2,'Second',2,1500),(3,'Empty',3,0);
            INSERT INTO words(lemma, status, sampleSentence) VALUES ('apple',0,'An apple'),('pear',1,'Pear');
            INSERT INTO subtitle_lines(videoId,startMs,textEn) VALUES
              (1,4300,'An apple'),(1,1500,'An apple'),(2,7000,'Another apple');
            INSERT INTO video_words VALUES (1,'apple',9,'An apple'),(1,'pear',1,'Pear'),(2,'apple',1,'Another apple');
            INSERT INTO word_groups VALUES (5,'Review','',0);
            INSERT INTO group_word_cross_ref VALUES (5,'apple',1);
        """)
        with self.db:
            for statement in MIGRATION:
                self.db.execute(statement.strip('"'))

    def test_all_dao_statements_prepare(self):
        self.assertGreater(len(QUERIES), 25)
        for name, query in QUERIES.items():
            with self.subTest(name=name):
                parameters = {key: 1 for key in re.findall(r':(\w+)', query)}
                self.db.execute("EXPLAIN " + query, parameters)

    def test_context_and_data_preservation(self):
        rows = self.db.execute(QUERIES["observeWordOccurrences"], {"lemma": "apple"})
        self.assertEqual([tuple(row) for row in rows], [
            (2, "Second", "Another apple", 7000, 1), (1, "First", "An apple", 1500, 9)])
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM group_word_cross_ref").fetchone()[0], 1)
        self.assertEqual(self.db.execute("PRAGMA foreign_key_check").fetchall(), [])
        self.assertEqual(tuple(self.db.execute(
            "SELECT importStage,totalTokenCount,lastPlayedPositionMs FROM videos WHERE id=1"
        ).fetchone()), ("READY", 10, 500))

    def test_late_explanation_preserves_state_and_paths(self):
        self.db.execute(QUERIES["updateStatuses"], dict(lemmas="apple", status=2, updatedAt=2))
        self.db.execute(QUERIES["updateWordAudio"], dict(lemma="apple", path="a.mp3"))
        self.db.execute(QUERIES["updateExplanationAudio"], dict(lemma="apple", path="b.mp3"))
        self.db.execute(QUERIES["updateWordExplanation"], dict(lemma="apple", phonetic="", shortDefEn="fruit",
            blurb="fruit", notes="", meaningZh="苹果", partOfSpeech="noun", aiSampleSentence="Red apple", updatedAt=3))
        word = self.db.execute(QUERIES["getWord"], dict(lemma="apple")).fetchone()
        self.assertEqual([word[k] for k in ("status", "wordAudioPath", "explanationAudioPath",
            "sampleSentence", "aiSampleSentence")], [2, "a.mp3", "b.mp3", "An apple", "Red apple"])
        stats = {r["id"]: r for r in self.db.execute(QUERIES["observeVideosWithStats"])}
        self.assertEqual([stats[1][k] for k in ("totalWords", "knownWords", "learningWords",
            "totalOccurrences", "knownOccurrences")], [2, 1, 1, 10, 9])
        self.assertEqual(stats[3]["totalOccurrences"], 0)

    def test_context_cues_and_clip_boundaries(self):
        self.db.execute("UPDATE subtitle_lines SET endMs=startMs+1250")
        self.db.execute("INSERT INTO subtitle_lines(videoId,startMs,textEn) VALUES (3,12,'Unrelated')")
        lines = list(self.db.execute(QUERIES["contextLines"], dict(lemma="apple")))
        self.assertEqual([(r["videoId"], r["startMs"]) for r in lines], [(2, 7000), (1, 1500), (1, 4300)])
        self.assertEqual(self.db.execute(QUERIES["cueEnd"], dict(id=1, start=4300)).fetchone()[0], 5550)
        self.assertIsNone(self.db.execute(QUERIES["cueEnd"], dict(id=2, start=4300)).fetchone())
        sorted_lines = self.db.execute(QUERIES["observeSubtitles"], dict(videoId=1))
        self.assertEqual([row["startMs"] for row in sorted_lines], [1500, 4300])

    def test_progress_is_scoped_to_media_id(self):
        self.db.execute("UPDATE videos SET playCount=0")
        for video, pos in [(1, 6000), (1, 7150), (2, 3210)]:
            self.db.execute(QUERIES["updatePlaybackPosition"], dict(videoId=video, posMs=pos))
        self.db.execute(QUERIES["incrementPlayCount"], dict(videoId=2))
        self.assertEqual([tuple(r) for r in self.db.execute(
            "SELECT lastPlayedPositionMs, playCount FROM videos ORDER BY id")], [(7150, 0), (3210, 1), (0, 0)])

    def test_rollback_and_resume(self):
        with self.assertRaises(sqlite3.IntegrityError), self.db:
            self.db.execute(QUERIES["deleteForVideo"], dict(videoId=1))
            self.db.execute(QUERIES["deleteVideoWords"], dict(videoId=1))
            self.db.execute("INSERT INTO video_words VALUES (999,'new',1,'',0)")
        self.assertEqual(len(self.db.execute(QUERIES["getSubtitles"], dict(videoId=1)).fetchall()), 2)
        self.assertEqual(self.db.execute("SELECT COUNT(*) FROM video_words").fetchone()[0], 3)
        for i, stage in enumerate(["TRANSLATING", "PARTIAL", "FAILED"], 1):
            self.db.execute(QUERIES["stage"], dict(stage=stage, message="", id=i))
        self.assertEqual([r["id"] for r in self.db.execute(QUERIES["interruptedImports"])], [1])


if __name__ == "__main__":
    unittest.main()