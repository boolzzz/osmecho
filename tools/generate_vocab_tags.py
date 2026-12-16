"""Build the offline exam index, keeping the bundled copy on source failure."""
import csv
from http.client import HTTPException
import io
import json
from pathlib import Path
import re
from urllib.request import urlopen

ECDICT = "https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.mini.csv"
TEM8 = "https://raw.githubusercontent.com/RealKai42/qwerty-learner/master/public/dicts/TEM8.json"
OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/vocab_tags.tsv"
TAGS = {"cet4": "4", "cet6": "6", "ielts": "I", "toefl": "T", "gre": "G"}
WORD = re.compile("[a-z]+")


def download(url):
    with urlopen(url, timeout=45) as response:
        return response.read().decode("utf-8-sig")


def dictionary_word(value):
    raw = value.strip()
    if not raw or raw[0].isupper() or not WORD.fullmatch(raw):
        return None
    return raw


def build_index(dictionary, exam):
    entries = {}
    for row in csv.DictReader(io.StringIO(dictionary)):
        word = dictionary_word(row["word"])
        if not word:
            continue
        tags = set(row["tag"].split())
        rank = max(0, int(row["frq"].strip() or 0))
        flags = {flag for tag, flag in TAGS.items() if tag in tags}
        if tags & {"zk", "gk"} or 1 <= rank <= 1500:
            flags.add("B")
        if flags or rank:
            previous, old_rank = entries.get(word, (set(), 0))
            entries[word] = (previous | flags, min(old_rank, rank) if old_rank and rank else old_rank or rank)
    if not entries:
        raise ValueError("Empty ECDICT index")
    names = {word for item in json.loads(exam) if (word := dictionary_word(item["name"]))}
    if not names:
        raise ValueError("Empty TEM8 index")
    for word in names:
        entries.setdefault(word, (set(), 0))[0].add("8")
    return "".join(f"{word}\t{''.join(flag for flag in 'B46ITG8' if flag in flags)}\t{rank}\n"
                   for word, (flags, rank) in sorted(entries.items()))


def generate(output=OUTPUT, fetch=download):
    try:
        index = build_index(fetch(ECDICT), fetch(TEM8))
        if index.count("\n") < 20_000:
            raise ValueError("Incomplete vocabulary data")
    except (OSError, HTTPException, ValueError, KeyError, TypeError, AttributeError, csv.Error) as error:
        if not output.is_file() or not output.stat().st_size:
            raise
        print(f"::warning::Keeping offline vocabulary: {error}")
        return False
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_suffix(".tmp")
    temporary.write_text(index, encoding="utf-8", newline="\n")
    temporary.replace(output)
    print(f"Vocabulary: {len(index.splitlines())} entries, {output.stat().st_size} bytes")
    return True


if __name__ == "__main__":
    generate()
