#!/usr/bin/env python3
"""
Split one Project Gutenberg plain-text ebook into chapters and paragraphs.

    python parse_text.py ../corpora/gutenberg/pg2000.txt     # print the chapter list

Rules (deliberately simple; fix odd books in overrides.yaml):
  - Only the text between the "*** START OF ..." and "*** END OF ..." lines is kept.
  - A paragraph is a block of lines between blank lines.
  - A block of one or two short lines that starts like a heading (CAPÍTULO, PARTE, LIBRO,
    CANTO, ACTO, ESCENA, JORNADA, TRATADO, PRÓLOGO, a bare Roman numeral, ...) starts a chapter.
    The short block right after it is taken as the chapter's title when it reads like one.
  - PARTE / LIBRO / TOMO headings followed straight away by another heading become a prefix
    for the chapters under them ("Segunda parte · Capítulo I").
  - Verse blocks (every line but the last short) keep their line breaks; prose lines are joined.
  - No headings found: one chapter, or sections of SECTION_SIZE paragraphs for long texts.
"""
from __future__ import annotations

import re
import sys
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path

SECTION_SIZE = 80          # paragraphs per section when a long text has no headings
SHORT = 55                 # a line shorter than this (not the last in its block) suggests verse
MAX_HEADING = 80

START = re.compile(r"^\*\*\* ?START OF (THE|THIS) PROJECT GUTENBERG", re.I)
END = re.compile(r"^\*\*\* ?END OF (THE|THIS) PROJECT GUTENBERG", re.I)

ROMAN = r"[IVXLCDM]+"
ORDINAL = (r"(PRIMER[OA]?|SEGUND[OA]|TERCER[OA]?|CUART[OA]|QUINT[OA]|SEXT[OA]|S[EÉ]PTIM[OA]|"
           r"OCTAV[OA]|NOVEN[OA]|D[EÉ]CIM[OA]|[UÚ]NIC[OA])")
NUM = rf"({ROMAN}|\d+|{ORDINAL})"
TOP_WORDS = r"(PARTE|LIBRO|TOMO|VOLUMEN)"
CHAPTER_WORDS = (r"(CAP[IÍ]TULO|CAP\.|CANTO|ACTO|ESCENA|JORNADA|TRATADO|CARTA|RIMA|CUADRO|"
                 r"NOVELA|LECCI[OÓ]N|ART[IÍ]CULO|SECCI[OÓ]N)")
SOLO_WORDS = (r"(PR[OÓ]LOGO|INTRODUCCI[OÓ]N|PREFACIO|PRELIMINAR|DEDICATORIA|EP[IÍ]LOGO|"
              r"CONCLUSI[OÓ]N|AL LECTOR|ADVERTENCIA|PERSONAJES|NOTAS)")

TOP_RE = re.compile(rf"^({NUM}\s+)?{TOP_WORDS}(\s+{NUM})?\b", re.I)
CHAPTER_RE = re.compile(rf"^{CHAPTER_WORDS}(\s+{NUM})?\b", re.I)
SOLO_RE = re.compile(rf"^{SOLO_WORDS}\.?$", re.I)
BARE_RE = re.compile(rf"^({ROMAN}|\d+)\.?$")     # "IV" or "IV." alone on a line


@dataclass
class Chapter:
    label: str
    paragraphs: list[str] = field(default_factory=list)


@dataclass
class Parsed:
    chapters: list[Chapter]
    form: str               # "prose" or "verse" (drama is decided from catalog subjects)
    verse_share: float


def clean_line(s: str) -> str:
    s = unicodedata.normalize("NFC", s.rstrip())
    s = s.replace("--", "—")                 # Gutenberg's typed dash for the raya
    s = re.sub(r"(?<!\w)_(.+?)_(?!\w)", r"\1", s)   # _italics_
    return s


def body_lines(raw: str) -> list[str]:
    lines = raw.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    start, end = 0, len(lines)
    for i, l in enumerate(lines):
        if START.match(l):
            start = i + 1
            break
    for i in range(len(lines) - 1, start - 1, -1):
        if END.match(lines[i]):
            end = i
            break
    return lines[start:end]


def blocks(lines: list[str]) -> list[list[str]]:
    out, cur = [], []
    for l in lines:
        if l.strip():
            cur.append(clean_line(l).strip())
        elif cur:
            out.append(cur)
            cur = []
    if cur:
        out.append(cur)
    return [b for b in out if not is_noise(b)]


def is_noise(b: list[str]) -> bool:
    text = " ".join(b)
    return bool(re.fullmatch(r"\[(Ilustraci[oó]n|Illustration)[^\]]*\]", text, re.I)) or \
        bool(re.fullmatch(r"[*\s.·]+", text))


def is_verse(b: list[str]) -> bool:
    return len(b) >= 2 and max(len(l) for l in b[:-1]) < SHORT


def heading_kind(b: list[str]) -> str | None:
    if len(b) > 2 or any(len(l) > MAX_HEADING for l in b):
        return None
    first = b[0].strip(" .:")
    if TOP_RE.match(first):
        return "top"
    if CHAPTER_RE.match(first) or SOLO_RE.match(first) or BARE_RE.match(b[0].strip()):
        return "chapter"
    return None


def looks_like_title(b: list[str]) -> bool:
    """A short block after a heading that names the chapter rather than starting its text."""
    text = " ".join(b)
    if len(b) > 3 or len(text) > 160 or heading_kind(b):
        return False
    if text.isupper():
        return True
    # "Que trata de la condición y ejercicio del famoso hidalgo..." / "De cómo..."
    return bool(re.match(r"^(Que|Qu[eé]|En que|Donde|De c[oó]mo|De lo|Del|De la|C[oó]mo)\b", text)) \
        and not text.endswith((",", ";"))


def tidy_label(s: str) -> str:
    s = " ".join(s.split()).strip(" .")
    if s.isupper():
        s = s.capitalize()
        s = re.sub(rf"\b({ROMAN})\b", lambda m: m.group(1).upper(), s, flags=re.I)
    return s


def paragraph_text(b: list[str]) -> str:
    return "\n".join(b) if is_verse(b) else " ".join(b)


def parse_text(raw: str, title: str = "Texto") -> Parsed:
    bs = blocks(body_lines(raw))
    body = [b for b in bs if not heading_kind(b)]
    verse_share = sum(is_verse(b) for b in body) / len(body) if body else 0.0

    chapters: list[Chapter] = []
    preamble: list[str] = []
    top: str | None = None
    i = 0
    while i < len(bs):
        b = bs[i]
        kind = heading_kind(b)
        if kind is None:
            text = paragraph_text(b)
            (chapters[-1].paragraphs if chapters else preamble).append(text)
            i += 1
            continue
        label = tidy_label(" ".join(b))
        nxt = bs[i + 1] if i + 1 < len(bs) else None
        if kind == "top" and nxt is not None and heading_kind(nxt) == "chapter":
            top = label
            i += 1
            continue
        if kind == "top":
            top = None
        i += 1
        if nxt is not None and looks_like_title(nxt):
            label = f"{label}. {tidy_label(' '.join(nxt))}"
            i += 1
        chapters.append(Chapter(f"{top} · {label}" if top and kind == "chapter" else label))

    # Drop empty chapters (a heading in a table of contents, say) and keep the front matter.
    chapters = [c for c in chapters if c.paragraphs]
    if preamble and chapters:
        chapters.insert(0, Chapter("Preliminares", preamble))
    if not chapters:
        paras = preamble
        if len(paras) <= SECTION_SIZE * 1.5:
            chapters = [Chapter(title, paras)]
        else:
            chapters = [Chapter(f"Sección {k // SECTION_SIZE + 1}", paras[k:k + SECTION_SIZE])
                        for k in range(0, len(paras), SECTION_SIZE)]
    form = "verse" if verse_share > 0.6 else "prose"
    return Parsed([c for c in chapters if c.paragraphs], form, round(verse_share, 3))


def parse_file(path: Path, title: str = "Texto") -> Parsed:
    raw = path.read_bytes().decode("utf-8", errors="replace").lstrip("﻿")
    return parse_text(raw, title)


if __name__ == "__main__":
    p = parse_file(Path(sys.argv[1]))
    print(f"form={p.form} verse_share={p.verse_share} chapters={len(p.chapters)}")
    for c in p.chapters:
        print(f"  {len(c.paragraphs):5}  {c.label}")
