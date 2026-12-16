import io
import itertools
from contextlib import redirect_stdout
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import generate_vocab_tags as vocab


class VocabularyTest(unittest.TestCase):
    def test_merge_and_sort(self):
        dictionary = ("word,tag,frq\nzone,zk,\nability,gk cet4,2000\nrare,gre toefl,0\n"
                      "often,,1500\nfirst,,1\nacademic,cet6 ielts,1501\nrank,,3000\n"
                      "zero,,0\nNew,zk,100\ntwo-words,cet4,1\n")
        exam = '[{"name":"academic"},{"name":"unique"},{"name":"two words"}]'
        self.assertEqual(vocab.build_index(dictionary, exam),
                         "ability\tB4\t2000\nacademic\t6I8\t1501\nfirst\tB\t1\n"
                         "often\tB\t1500\nrank\t\t3000\nrare\tTG\t0\nunique\t8\t0\nzone\tB\t0\n")

    def test_skip_proper_names(self):
        dictionary = "word,tag,frq\neconomy,cet4,2001\n Harris ,zk,1\nObama,gre,1\nbrown,,1800\n"
        exam = '[{"name":" Kamala "},{"name":"London"},{"name":"Brown"},{"name":"economy"}]'
        self.assertEqual(vocab.build_index(dictionary, exam), "brown\t\t1800\neconomy\t48\t2001\n")

    def test_keep_existing_on_failure(self):
        with TemporaryDirectory() as directory, redirect_stdout(io.StringIO()):
            output = Path(directory) / "index.tsv"
            output.write_bytes(b"old\tB\t0\n")
            for failed in (vocab.ECDICT, vocab.TEM8):
                def fetch(url):
                    if url == failed:
                        raise TimeoutError("offline")
                    return "word,tag,frq\nold,zk,1\n"
                self.assertFalse(vocab.generate(output, fetch))
                self.assertEqual(output.read_bytes(), b"old\tB\t0\n")
            self.assertFalse(vocab.generate(output, lambda url: "invalid"))
            self.assertEqual(output.read_bytes(), b"old\tB\t0\n")

    def test_full_replacement(self):
        words = itertools.islice(itertools.product("abcdefghijklmnopqrstuvwxyz", repeat=4), 20000)
        dictionary = "word,tag,frq\n" + "".join("".join(word) + ",cet4,0\n" for word in words)
        with TemporaryDirectory() as directory:
            output = Path(directory) / "index.tsv"
            self.assertTrue(vocab.generate(output, {vocab.ECDICT: dictionary, vocab.TEM8: '[{"name":"aaaa"}]'}.__getitem__))
            rows = output.read_bytes().splitlines()
            self.assertEqual(len(rows), 20000)
            self.assertEqual(rows[0], b"aaaa\t48\t0")

    def test_bundled_index(self):
        rows = vocab.OUTPUT.read_text(encoding="utf8").splitlines()
        words = [row.split("\t")[0] for row in rows]
        self.assertEqual(words, sorted(set(words)))
        self.assertFalse(set(words) & set(
            "kamala harris obama walz pelosi ohio michigan pennsylvania florida georgia arizona nevada "
            "wisconsin virginia israel gaza palestine iran iraq vietnam mexico afghanistan germany poland nato london".split()
        ))
        for row in rows:
            self.assertRegex(row, r"^[a-z]+\t[B46ITG8]*\t[0-9]+$")
        self.assertGreaterEqual(sum("B" in row for row in rows), 300)
        for flag in "46I8":
            self.assertTrue(any(flag in row.split("\t")[1] for row in rows))


if __name__ == "__main__":
    unittest.main()
