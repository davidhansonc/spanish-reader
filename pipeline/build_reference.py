#!/usr/bin/env python3
"""
Add the Reference section's extra dictionaries and thesauruses to dictionary.db
(run after build_dict.py; sources come from fetch_reference.py).

  wikc      Wikcionario: definitions in Spanish, examples, synonyms (CC BY-SA)
  drae1899  Real Academia Española, Diccionario de la lengua castellana, 1899
            (public domain; OCR text, so with misprints)
  wordnet   Spanish WordNet (MCR 3.0, CC BY 3.0) on Princeton WordNet 3.0: synonyms by
            sense, opposites, broader and narrower words
  openthes  OpenThesaurus-es (LGPL 2.1): groups of synonyms

Usage:
  python pipeline/fetch_reference.py
  python pipeline/build_reference.py dist/dictionary.db [--src corpora/reference]

Tables (additions; dictionary.db's schema_version stays 1, and the app treats
them as optional):
  sources(id, name, kind, license, url, entries, ord)    kind: dictionary | thesaurus
  articles(source, key, word, pos, body)   key = es_morph.fold(word); one row per
      word and part of speech, in the source's order. body is JSON:
        wikc       {"ety": text, "senses": [{"g": definition, "q": labels, "x": example,
                    "syn": [...], "ant": [...], "up": [...], "down": [...]}]}
        drae1899   {"t": [sense, sense, ...], "p": page of the scan, as in its /page/n<p> links}
        wordnet,   {"senses": [{"g": English gloss, "syn": [...], "ant": [...],
        openthes                "up": [...], "down": [...]}]}   (absent when empty)
"""
from __future__ import annotations

import argparse
import bisect
import bz2
import collections
import difflib
import gzip
import html
import io
import json
import re
import sqlite3
import sys
import tarfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from es_morph import fold  # noqa: E402

DEFAULT_SRC = Path(__file__).resolve().parent.parent / "corpora" / "reference"

SOURCES = [
    # id, name, kind, license, url
    ("wikc", "Wikcionario", "dictionary", "CC BY-SA 3.0", "https://es.wiktionary.org"),
    ("drae1899", "Diccionario de la Academia (1899)", "dictionary", "Public domain",
     "https://archive.org/details/diccionariodela00acaduoft"),
    ("wordnet", "Spanish WordNet (MCR 3.0)", "thesaurus", "CC BY 3.0; WordNet license",
     "https://adimen.si.ehu.es/web/MCR/"),
    ("openthes", "OpenThesaurus-es", "thesaurus", "LGPL 2.1", "https://github.com/LibreOffice/dictionaries"),
]


def unique(words):
    return list(dict.fromkeys(w for w in words if w))


# ---------------------------------------------------------------- Wikcionario

# Section headings that hold definitions: template name -> part of speech (the app's codes).
WIKC_POS = [
    ("sustantivo propio", "prop"), ("sustantivo", "n"), ("adjetivo", "adj"), ("verbo", "v"),
    ("adverbio", "adv"), ("preposición", "prep"), ("pronombre", "pron"), ("conjunción", "conj"),
    ("interjección", "interj"), ("artículo", "art"), ("numeral", "num"), ("prefijo", "prefix"),
    ("sufijo", "suffix"), ("locución", "phrase"), ("refrán", "proverb"), ("contracción", "contraction"),
    ("sigla", "abbrev"), ("abreviatura", "abbrev"), ("onomatopeya", "interj"), ("dígrafo", "letter"),
    ("letra", "letter"), ("partícula", "particle"),
]
# Entries that say nothing beyond "a form of" or "a surname" are left out.
WIKC_SKIP = re.compile(
    r"\{\{\s*(forma |f\.|gerundio|participio|infinitivo|apellido|antropónimo|enclítico)", re.I)
WIKC_LISTS = {
    "sinónimo": "syn", "sinónimos": "syn", "antónimo": "ant", "antónimos": "ant",
    "hiperónimo": "up", "hiperónimos": "up", "hipónimo": "down", "hipónimos": "down",
}
USO = {"utcs": "usado también como sustantivo", "utca": "usado también como adjetivo",
       "utcp": "usado también como pronominal", "utcprnl": "usado también como pronominal",
       "utci": "usado también como intransitivo", "utct": "usado también como transitivo",
       "umcp": "usado más como pronominal", "umep": "usado más en plural", "utep": "usado también en plural"}


def split_args(inner: str) -> tuple[str, list[str], dict[str, str]]:
    """'plm|a|b=c' -> ('plm', ['a'], {'b': 'c'}). inner holds no nested templates."""
    # A | inside [[...]] doesn't separate arguments.
    parts = re.split(r"\|(?![^\[]*\]\])", inner)
    pos, named = [], {}
    for p in parts[1:]:
        m = re.match(r"\s*([\wáéíóúñ-]+)\s*=(.*)", p, re.S)
        if m:
            named[m[1]] = m[2].strip()
        else:
            pos.append(p.strip())
    return parts[0].strip(), pos, named


def wikc_template(m) -> str:
    name, a, kw = split_args(m[1])
    first = a[0] if a else ""
    n = name.lower()
    if n in ("plm", "ucf"):
        w = kw.get("alt") or (a[1] if len(a) > 1 else first)
        return w[:1].upper() + w[1:]
    if n in ("l", "enlace"):
        return (a[2] if len(a) > 2 else a[1] if len(a) > 1 else first)
    if n == "l+":
        return kw.get("alt") or (a[1] if len(a) > 1 else first)
    if n == "impropia":
        return first
    if n == "sustantivo de verbo":
        return f"Acción o efecto de {first}"
    if n == "sustantivo de adjetivo":
        return f"Condición o carácter de {first}"
    if n == "adjetivo de sustantivo":
        art = a[1] if len(a) > 1 else ""
        return f"Que pertenece o concierne {art if art in ('al', 'a la', 'a los', 'a las') else 'a'} {first}"
    if n == "adjetivo de verbo":
        return f"Que {a[1] if len(a) > 1 else first}"
    if n == "adverbio de adjetivo":
        return f"De un modo {first}"
    if n == "gentilicio":
        return f"Originario, relativo a, o propio de {first}"
    if n in ("diminutivo", "aumentativo", "superlativo"):
        return f"{n.capitalize()} de {first}"
    if n in ("variante", "grafía", "grafía obsoleta", "grafía rara", "grafía informal"):
        return f"{'Variante' if n == 'variante' else 'Grafía' + n[6:]} de {first}"
    if n == "forma":
        return f"{(a[1] if len(a) > 1 else 'Forma de').strip()} {first}"
    if n in ("subíndice", "superíndice", "sub", "sup", "versalita", "destacado"):
        return first
    return ""


REF = re.compile(r"<ref[^>/]*/>|<ref.*?</ref>|<!--.*?-->|<math>.*?</math>", re.S)
TEMPLATE = re.compile(r"\{\{([^{}]*)\}\}")


def wiki_text(t: str) -> str:
    """Wikitext to plain text."""
    t = REF.sub("", t)
    for _ in range(4):
        new = TEMPLATE.sub(wikc_template, t)
        if new == t:
            break
        t = new
    t = re.sub(r"\[\[(?:Archivo|File|Imagen|Image|Categoría):[^\[\]]*\]\]", "", t, flags=re.I)
    t = re.sub(r"\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)\]\]", r"\1", t)
    t = re.sub(r"\[https?://\S+\s*([^\]]*)\]", r"\1", t)
    t = re.sub(r"'{2,}|</?[a-zA-Z][^>]*>|\{\{|\}\}|\[\[|\]\]", "", t)
    t = re.sub(r"\s+", " ", html.unescape(t)).strip()
    t = re.sub(r"\(\s*\)", "", t)
    return re.sub(r"\s+([.,;:)])", r"\1", t).strip()


def balanced_lines(body: str):
    """The lines of a section, joining those broken inside a template."""
    buf = ""
    for line in body.split("\n"):
        buf = f"{buf} {line}" if buf else line
        if buf.count("{{") > buf.count("}}") and len(buf) < 5000:
            continue
        yield buf
        buf = ""
    if buf:
        yield buf


def wikc_label(raw: str) -> str:
    """What stands between the number and the colon: a field ({{milicia}}) or plain words."""
    out = []
    for m in TEMPLATE.finditer(raw):
        name, a, kw = split_args(m[1])
        # Not citations ({{DRAE2001}}, {{DLC1914}}) or typographical ones.
        if name.lower() in ("ucf", "plm", "-sub") or re.match(r"[A-ZÑ][A-Za-zñ]*\d{4}|[A-Z]{3}|cita", name):
            continue
        out.append(" ".join([name.lower()] + [x.lower() for x in a]))
    plain = wiki_text(TEMPLATE.sub("", raw)).strip(" .,;")
    if plain:
        out.append(plain)
    return ", ".join(out)


def split_definition(line: str):
    """';2 {{náutica}}: Text' -> (label, text), or None. The colon must be outside templates and links."""
    m = re.match(r";\s*\d+\w?\s*", line)
    if not m:
        return None
    depth = 0
    for i in range(m.end(), len(line)):
        if line.startswith(("{{", "[["), i):
            depth += 1
        elif line.startswith(("}}", "]]"), i):
            depth -= 1
        elif line[i] == ":" and depth <= 0:
            return line[m.end():i], line[i + 1:]
    return "", line[m.end():]


def spanish_part(text: str) -> str:
    """Only the Spanish sections of a page: from {{lengua|es}} or {{ES|...}} to the next language."""
    text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
    marks = [(m.start(), m.end(), m[1].lower() if m[1] else m[2].lower())
             for m in re.finditer(r"^=*\s*\{\{\s*(?:lengua\|([\w-]+)|([A-Z]{2,3}(?:-ES)?)(?=[|}]))[^{}]*\}\}\s*=*\s*$",
                                  text, re.M)]
    out = []
    for i, (_, end, code) in enumerate(marks):
        if code == "es":
            out.append(text[end:marks[i + 1][0] if i + 1 < len(marks) else len(text)])
    return "\n".join(out)


def parse_wikc_page(text: str):
    """Yield (pos, body) for each part of speech of the Spanish entry."""
    pieces = re.split(r"^(=+[^=\n].*?=+)\s*$", spanish_part(text), flags=re.M)
    ety = ""
    for lead in [("", pieces[0])] + list(zip(pieces[1::2], pieces[2::2])):
        heading, body = lead
        inner = heading.strip("= ").strip()
        for m in re.finditer(r"^(?:\{\{\s*etimología2?\s*\|([^{}]*(?:\{\{[^{}]*\}\}[^{}]*)*)\}\}|)(.*)$", body, re.M):
            if (m[1] or inner.lower().startswith("etimología")) and not heading.startswith("=={{"):
                e = wikc_etymology(m[1], m[2])
                if e:
                    ety = e
                    break
        pos = next((p for name, p in WIKC_POS if re.match(r"\{\{\s*" + name, inner, re.I)), None)
        if pos is None:
            continue
        senses = []
        for line in balanced_lines(body):
            d = split_definition(line.strip())
            if d:
                label, g = d
                if WIKC_SKIP.search(g):
                    senses.append(None)
                    continue
                text_g = wiki_text(g)
                senses.append({"g": text_g, "q": wikc_label(label)} if text_g and not text_g.startswith(("Archivo:", "Imagen:")) else None)
                continue
            if not senses or senses[-1] is None:
                continue
            add_wikc_detail(senses[-1], line.strip())
        kept = [{k: v for k, v in s.items() if v} for s in senses if s]
        if kept:
            out = {"senses": kept}
            if ety:
                out["ety"] = ety
            yield pos, out


def wikc_etymology(args: str | None, rest: str) -> str:
    """The etymology line, when it is written out; {{etimología|la|felix}} -> "Del latín felix"."""
    langs = {"la": "latín", "osp": "castellano antiguo", "fr": "francés", "it": "italiano", "ar": "árabe",
             "xaa": "árabe hispánico", "grc": "griego antiguo", "en": "inglés", "de": "alemán", "pt": "portugués",
             "ca": "catalán", "eu": "euskera", "nah": "náhuatl", "qu": "quechua", "tnq": "taíno",
             "fro": "francés antiguo", "pro": "provenzal antiguo", "got": "gótico", "frk": "fráncico",
             "gl": "gallego", "nl": "neerlandés"}
    head = ""
    if args:
        _, a, kw = split_args("e|" + TEMPLATE.sub(wikc_template, args))
        if len(a) >= 2 and a[0] in langs:
            head = f"Del {langs[a[0]]} {kw.get('alt') or a[1]}"
            if len(a) > 2 and a[2] and a[2] not in langs:
                head += f" ('{a[2]}')"
        elif a and a[0] == "sufijo" and len(a) >= 3:
            head = f"De {a[1]} y el sufijo {'-' + a[2].lstrip('-')}"
        elif a and a[0] == "prefijo" and len(a) >= 3:
            head = f"Del prefijo {a[1].rstrip('-') + '-'} y {a[2]}"
        elif len(a) == 1 and " " in a[0]:
            head = a[0]
        else:
            return ""
    text = wiki_text(head + rest).strip(" .")
    return text if len(text) > 3 else ""


def add_wikc_detail(sense: dict, line: str) -> None:
    line = REF.sub("", line)
    m = re.match(r"[:*]*\s*\{\{\s*([^{}|]+?)\s*\|(.*)\}\}", line)
    if m:
        name = m[1].lower()
        _, a, kw = split_args("x|" + TEMPLATE.sub(wikc_template, m[2]))
        if kw.get("leng", "es") != "es":
            return
        if name in WIKC_LISTS:
            k = WIKC_LISTS[name]
            words = [wiki_text(w) for w in a]
            sense[k] = unique(sense.get(k, []) + [w for w in words if w and len(w) < 60])
        elif name in ("uso", "ámbito"):
            words = [USO.get(w.lower(), USO["utcs"] if w.startswith("utcs") else w) for w in map(wiki_text, a)]
            words = [w for w in words if w and not re.fullmatch(r"[us][a-z]{3}|[yo]", w)]   # other codes
            sense["q"] = ", ".join(unique([sense.get("q", "")] + words))
        elif name == "ejemplo" and a and "x" not in sense:
            sense["x"] = clip(wiki_text(a[0]))
        return
    if "x" not in sense and line.startswith("::"):
        ex = clip(wiki_text(line.lstrip(":* ")))
        if ex:
            sense["x"] = ex


def clip(t: str, limit: int = 320) -> str:
    return t if len(t) <= limit else t[:limit].rsplit(" ", 1)[0] + "…"


def read_wikc(path: Path):
    with bz2.open(path) as f:
        for _, el in ET.iterparse(f):
            if not el.tag.endswith("}page"):
                continue
            title = el.findtext("{*}title")
            if el.findtext("{*}ns") == "0":
                text = el.findtext("{*}revision/{*}text") or ""
                if "|es" in text or "{{ES" in text:
                    for pos, body in parse_wikc_page(text):
                        yield title, pos, body
            el.clear()


# ---------------------------------------------------------------- Academy dictionary, 1899

LETTERS = "a-záéíóúñüçàèìòùâêîôûäëïö"
# "Hidalgo, ga." / "Adarga." / "Alosna, f.": the word, then its feminine ending unless that is a part of speech.
HEAD = re.compile(
    rf"[^\w(]{{0,3}}([A-Z{LETTERS}][A-Z{LETTERS}^'’-]*(?: [{LETTERS}]+)?)"
    r"((?:, ?-?(?!(?:m|f|n|a|r|s|p|v|c|t|í|adj|adv|com|prep|part|in|ni|rn|iii|interj|conj|pron|fig|ant|pl|d|aum)\b)"
    r"[A-Za-záéíóúñ]{1,7}(?=\.))?) ?(?:([.,]) ?|(?=\())(?=\S)")
# What follows a headword: an etymology in parentheses or a part-of-speech abbreviation
# (with the ways the OCR misreads the one-letter ones).
AFTER = re.compile(
    r"\(|(?:adj|adv|m|f|n|a|r|s|com|prep|conj|interj|pron|art|ant|part|pl|aum|d|expr|loc|amb|v|p|dim|sup|"
    r"despect|fam|contracc|num|ni|ra|va|in|rn|í|t|í'|coni|c|tr|imp|impers|poet|Germ|refl|rec)\. ?")
OCR_POS = {"ni": "m", "ra": "m", "va": "m", "in": "m", "rn": "m", "í": "f", "coni": "com"}
# Two or three strokes standing for the dictionary's "||" between senses.
BARS = r"[|¡!\]\[Ii1l{}\\íHf/']"


def old_sort_key(word: str) -> str:
    """Alphabetical order of 1899: ch and ll are letters of their own, after c and l."""
    k = fold(word).replace("ch", "c~").replace("ll", "l~").replace("ñ", "n~")
    return re.sub(r"[^a-z~]", "", k)


def clean_drae(t: str) -> str:
    t = re.sub(r"\s+", " ", t)
    t = re.sub(r"\s\S?[|]\S?\s| jl ", " || ", t)
    t = re.sub(r"\s\|\|\s|(?<=[.)»:;?!]) ?" + BARS + r"{2,3} (?=\S)", " || ", t)
    t = re.sub(r"(?<=[.)]) [H1il|¡f\\] (?=[A-ZÁÉÍÓÚ])", " || ", t)
    t = re.sub(rf"([{LETTERS}])[-¬] (?=[{LETTERS}])", r"\1", t)      # words broken at a line end
    t = re.sub(r"\^", "", t)
    return re.sub(r"\s+([.,;:])", r"\1", t).strip()


# Bad or repeated photographs, left out of the scan as shown (addToAccessFormats in its
# scandata.xml) though their OCR is in the text.
DELETED_LEAVES = {0, 8, 9, 66, 67, 68, 69, 596, 597, 1038, 1039, 1042, 1043, 1052, 1053, 1072, 1073,
                  1080, 1081, 1092, 1093, 1112, 1113, 1118, 1119, 1121, 1122, 1123, 1124, 1125}


def drae_lines(text: str, pages: list, deleted=frozenset(DELETED_LEAVES)):
    """
    (page, line) of the dictionary proper: A to Zuzón, without running heads and page numbers.
    The page is its place in the scan as shown (archive.org/details/.../page/n<page>).
    """
    started = False
    shown = [p for leaf, p in enumerate(pages) if leaf not in deleted]
    for i, p in enumerate(shown):
        for line in text[p[0]:p[1]].split("\n"):
            line = re.sub(r"\s+", " ", line).strip()
            if re.match(r"SUPLEMENTO\b", line) and started:
                return
            if not started:
                started = bool(re.match(r"A\. f\. ", line))
                if not started:
                    continue
            if not line or re.fullmatch(r"[\W\d]*|[A-ZÁÉÍÓÚÑ\W]{1,5}|\W*\d+\W*", line):
                continue
            yield i, line


def longest_ordered(keys: list[str]) -> set[int]:
    """Indexes of a longest non-decreasing run through keys (patience sorting)."""
    tails, tail_idx, prev = [], [], [-1] * len(keys)
    for i, k in enumerate(keys):
        j = bisect.bisect_right(tails, k)
        prev[i] = tail_idx[j - 1] if j else -1
        if j == len(tails):
            tails.append(k)
            tail_idx.append(i)
        else:
            tails[j] = k
            tail_idx[j] = i
    out, i = set(), tail_idx[-1] if tail_idx else -1
    while i >= 0:
        out.add(i)
        i = prev[i]
    return out


def edits(word: str):
    """Words one letter away, or with a common OCR confusion undone."""
    abc = "abcdefghijklmnñopqrstuvwxyz"
    for i in range(len(word) + 1):
        a, b = word[:i], word[i:]
        if b:
            yield a + b[1:]
            for c in abc:
                yield a + c + b[1:]
        for c in abc:
            yield a + c + b
        for wrong, right in (("rn", "m"), ("ni", "m"), ("in", "m"), ("m", "rn"), ("n", "ri"), ("ii", "u"),
                             ("il", "ll"), ("li", "h"), ("cl", "d"), ("ti", "n")):
            if b.startswith(wrong):
                yield a + right + b[len(wrong):]


# A headword too damaged for HEAD; used only if a known word fits in its place.
MISREAD = re.compile(r"(\S{2,24}?)((?:, ?[a-zñ]{2,3}(?=\.))?)[.,] ?(?=\S)")
MERGED = re.compile(rf"(?<=[.)»] )(?=([A-ZÁÉÍÓÚÑÜ][{LETTERS}]+)(?:, [a-zñ]{{2,3}})?[.,] ?(\(D|\w{{1,4}}\. ))")


def split_merged(lines, known: dict[str, str]) -> list:
    """The OCR sometimes runs entries together in one line; start a new line at each known headword."""
    out, last = [], ""
    for page, line in lines:
        m = HEAD.match(line)
        if m and fold(m[1]) in known:
            last = old_sort_key(m[1])
        at = 0
        for m in MERGED.finditer(line):
            k = old_sort_key(m[1])
            if (m.start() and fold(m[1]) in known and last < k and k[:2] == last[:2]
                    and AFTER.match(line, m.start(2))):
                out.append((page, line[at:m.start()].strip()))
                at, last = m.start(), k
        out.append((page, line[at:]))
    return out


def readable_share(line: str, vocabulary) -> float:
    """How much of a line is real words; a few pages of the scan came out as noise."""
    words = [fold(w) for w in re.findall(r"[^\W\d_]{3,}", re.sub(r"(\w)- (\w)", r"\1\2", line))]
    return sum(w in vocabulary for w in words) / len(words) if len(words) > 3 else 1.0


def parse_drae(text: str, pages: list, known: dict[str, str], vocabulary, deleted=frozenset(DELETED_LEAVES)):
    """
    Yield (word, body). known: fold(word) -> spelling, for words other dictionaries have.
    vocabulary: every folded word form, to tell text from noise.

    A line opens an entry when it starts like one and its headword keeps alphabetical order;
    a headword the OCR misread is corrected to a known word that fits between its neighbours.
    """
    lines = split_merged(drae_lines(text, pages, deleted), known)
    # (line number, headword, its feminine ending, where the text starts, whether it reads as a headword)
    cands = []
    for n, (_, line) in enumerate(lines):
        m = HEAD.match(line)
        after = m and AFTER.match(line, m.end())
        if m and (after and m[1][0].isupper() or fold(m[1]) in known
                  and (after or m[3] == "." and m[1][0].isupper())):
            cands.append((n, m[1].replace("^", ""), m[2], m.end(), True))
        elif (m := MISREAD.match(line)) and AFTER.match(line, m.end()):
            cands.append((n, m[1], m[2], m.end(), False))
    keys = [old_sort_key(c[1]) for c in cands]
    readable = [i for i, c in enumerate(cands) if c[4]]
    order = sorted(readable[j] for j in longest_ordered([keys[i] for i in readable]))
    good = set(order)
    alphabet = sorted((old_sort_key(k), k) for k in known)
    heads = {fold(cands[i][1]) for i in good}
    words = {}                                    # candidate -> headword to print
    for i, (_, w, _, _, _) in enumerate(cands):
        k = fold(w)
        if i in good and k in known:
            words[i] = w
            continue
        j = bisect.bisect_left(order, i)
        lo = keys[order[j - 1]] if j else ""
        j += i in good
        hi = keys[order[j]] if j < len(order) else "~"
        if i in good:
            fit = {e for e in edits(k) if e in known and e not in heads and e[-1] == k[-1]
                   and lo <= old_sort_key(e) <= hi}
            words[i] = known[fit.pop()] if len(fit) == 1 else w
            continue
        if cands[i][4] and k in known and w[0].isupper() and k not in heads:
            words[i] = w                          # a neighbour is misread, not this one
            continue
        # Out of order, so misread: the known word between its neighbours that looks most like it.
        window = alphabet[bisect.bisect_left(alphabet, (lo,)):bisect.bisect_right(alphabet, (hi, "~"))]
        scored = sorted(((difflib.SequenceMatcher(None, k, e).ratio(), e)
                         for _, e in window[:400] if e not in heads), reverse=True)[:2]
        best, second = (scored + [(0, ""), (0, "")])[:2]
        if best[0] >= 0.7 and best[0] - second[0] > 0.04 or best[0] >= 0.57 and best[0] - second[0] > 0.12:
            words[i] = known[scored[0][1]]
    starts = {cands[i][0]: (w, cands[i][2], cands[i][3]) for i, w in words.items()}
    entries, cur = [], None
    for n, (page, line) in enumerate(lines):
        if n in starts:
            w, extra, end = starts[n]
            cur = [w, extra, page, line[end:]]
            entries.append(cur)
        elif cur and readable_share(line, vocabulary) >= 0.5:
            cur[3] += " " + line
    for w, extra, page, body in entries:
        body = re.sub(r"^((?:\([^()]*\),? ?)?)(\w{1,4})(?=\.)", lambda m: m[1] + OCR_POS.get(m[2], m[2]), body)
        word = w.lower()
        k = fold(word)
        if k in known and known[k].lower() != known[k] and word != k:
            word = w
        senses = [s.strip() for s in clean_drae(body).split(" || ")]
        senses = [s for s in senses if s]
        if senses:
            yield word + extra.lower().rstrip(), {"t": senses, "p": page}


# ---------------------------------------------------------------- thesauruses


def parse_openthes(path: Path):
    """MyThes format: 'word|n' then n lines '(pos)|syn|syn...'."""
    with path.open(encoding="iso-8859-1") as f:
        next(f)
        word, senses = None, []
        for line in f:
            parts = [p.strip() for p in line.rstrip("\n").split("|")]
            if len(parts) == 2 and parts[1].isdigit():
                if senses:
                    yield word, {"senses": senses}
                word, senses = parts[0], []
            elif len(parts) > 1:
                syn = unique(p for p in parts[1:] if p != word)
                if syn:
                    senses.append({"syn": syn})
        if senses:
            yield word, {"senses": senses}


def tar_xml(path: Path):
    with tarfile.open(path) as t:
        for m in t:
            if m.name.endswith(".xml"):
                return io.BytesIO(t.extractfile(m).read())
    raise ValueError(f"no XML in {path}")


POS_WN = {"n": "n", "v": "v", "a": "adj", "s": "adj", "r": "adv"}


def parse_wordnet(es_xml, en_xml):
    """Yield (word, pos, body); a sense is a synset, with the English gloss and the Spanish words around it."""
    words = collections.defaultdict(list)          # synset -> Spanish words
    entries = collections.defaultdict(list)        # (word, pos) -> synsets
    for _, el in ET.iterparse(es_xml):
        if el.tag == "LexicalEntry":
            lemma = el.find("Lemma")
            w = lemma.get("writtenForm").replace("_", " ")
            for s in el.findall("Sense"):
                sid = s.get("synset").removeprefix("omw-es-")
                words[sid].append(w)
                entries[(w, POS_WN.get(lemma.get("partOfSpeech"), "n"))].append(sid)
            el.clear()
    gloss, up, down, ant, of_sense, ant_senses, rank = {}, {}, collections.defaultdict(list), \
        collections.defaultdict(set), {}, [], {}
    for _, el in ET.iterparse(en_xml):
        if el.tag == "LexicalEntry":
            for i, s in enumerate(el.findall("Sense")):
                sid = s.get("synset").removeprefix("omw-en-")
                of_sense[s.get("id")] = sid
                n = sum(int(c.text or 0) for c in s.findall("Count"))
                rank[sid] = max(rank.get(sid, 0), n)
                for r in s.findall("SenseRelation"):
                    if r.get("relType") == "antonym":
                        ant_senses.append((sid, r.get("target")))
            el.clear()
        elif el.tag == "Synset":
            sid = el.get("id").removeprefix("omw-en-")
            gloss[sid] = (el.findtext("Definition") or "").strip()
            for r in el.findall("SynsetRelation"):
                t = r.get("target").removeprefix("omw-en-")
                if r.get("relType") in ("hypernym", "instance_hypernym"):
                    up.setdefault(sid, []).append(t)
                    down[t].append(sid)
            el.clear()
    for sid, target in ant_senses:
        if target in of_sense:
            ant[sid].add(of_sense[target])
    for (w, pos), synsets in entries.items():
        senses = []
        # Commonest senses first, by how often the English words were counted in them.
        for sid in sorted(dict.fromkeys(synsets), key=lambda s: -rank.get(s, 0)):
            def near(ids, limit):
                return unique(x for t in ids for x in words.get(t, []) if x != w)[:limit]
            s = {"g": gloss.get(sid, ""), "syn": near([sid], 30), "ant": near(sorted(ant.get(sid, ())), 12),
                 "up": near(up.get(sid, ()), 8), "down": near(down.get(sid, ()), 24)}
            s = {k: v for k, v in s.items() if v}
            if len(s) > 1:                          # something besides the gloss
                senses.append(s)
        if senses:
            yield w, pos, {"senses": senses}


# ---------------------------------------------------------------- build


def build(db: Path, src: Path) -> dict:
    t0 = time.time()
    con = sqlite3.connect(db)
    con.executescript(
        """
        DROP TABLE IF EXISTS sources;
        DROP TABLE IF EXISTS articles;
        CREATE TABLE sources(id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL,
            license TEXT NOT NULL, url TEXT NOT NULL, entries INTEGER NOT NULL, ord INTEGER NOT NULL);
        CREATE TABLE articles(id INTEGER PRIMARY KEY, source TEXT NOT NULL REFERENCES sources(id),
            key TEXT NOT NULL, word TEXT NOT NULL, pos TEXT NOT NULL, body TEXT NOT NULL);
        """
    )

    def add(source, rows):
        con.executemany(
            "INSERT INTO articles(source, key, word, pos, body) VALUES (?,?,?,?,?)",
            ((source, fold(key), word, pos, json.dumps(body, ensure_ascii=False, separators=(",", ":")))
             for key, word, pos, body in rows))

    add("wikc", ((w, w, pos, body) for w, pos, body in read_wikc(src / "wikcionario.xml.bz2")))
    add("openthes", ((w, w, "", body) for w, body in parse_openthes(src / "th_es_v2.dat")))
    add("wordnet", ((w, w, pos, body) for w, pos, body in
                    parse_wordnet(tar_xml(src / "omw-es.tar.xz"), tar_xml(src / "omw-en.tar.xz"))))

    known = {}
    for w, in con.execute("SELECT word FROM entries UNION SELECT word FROM articles"):
        if " " not in w and (fold(w) not in known or w.islower()):
            known[fold(w)] = w
    with gzip.open(src / "drae1899.txt.gz", "rt", encoding="utf-8") as f:
        text = f.read()
    with gzip.open(src / "drae1899_pages.json.gz", "rt", encoding="utf-8") as f:
        pages = json.load(f)
    vocabulary = set(known) | {k for k, in con.execute("SELECT key FROM forms")}
    add("drae1899", ((w.split(",")[0], w, "", body) for w, body in parse_drae(text, pages, known, vocabulary)))

    counts = dict(con.execute("SELECT source, count(*) FROM articles GROUP BY source"))
    con.executemany("INSERT INTO sources VALUES (?,?,?,?,?,?,?)",
                    [(*s, counts.get(s[0], 0), i) for i, s in enumerate(SOURCES)])
    con.execute("CREATE INDEX articles_key ON articles(key, source)")
    con.commit()
    con.execute("VACUUM")
    con.close()
    report = {**counts, "size_mb": round(db.stat().st_size / 1e6, 1), "seconds": round(time.time() - t0)}
    print(json.dumps(report, indent=2))
    return report


# Fewer entries than this means a source changed or a parser broke.
MINIMUM = {"wikc": 40_000, "drae1899": 45_000, "wordnet": 30_000, "openthes": 20_000}


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("db", type=Path, help="dictionary.db made by build_dict.py")
    ap.add_argument("--src", type=Path, default=DEFAULT_SRC)
    args = ap.parse_args(argv)
    report = build(args.db, args.src)
    short = {s: report.get(s, 0) for s, n in MINIMUM.items() if report.get(s, 0) < n}
    if short:
        print(f"too few entries: {short}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
