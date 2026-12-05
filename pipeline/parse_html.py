#!/usr/bin/env python3
"""
Split a Project Gutenberg HTML book into chapters and paragraphs.

Gutenberg HTML has no fixed markup for chapters: some books use <h2> per
chapter, some <h3> under <h1> parts (Don Quijote), some only a <p> that says
"Tratado Primero" (Lazarillo). So:

  1. Walk the body in order and collect blocks: headings (h1-h6) and paragraphs
     (<p>, verse stanzas). Gutenberg's licence, tables of contents, transcriber
     credits and empty spacer paragraphs are dropped.
  2. If the book has no real headings, promote paragraphs that look like one
     ("Capítulo IV", "Tratado segundo", "Prólogo", "XII", "-III-").
  3. Group consecutive headings (e.g. "-I-" followed by "Perdido") and pick the
     chapter level: the shallowest heading level that marks at least half as
     many text-bearing sections as the most common level. Shallower headings
     are parts ("Segunda parte"), deeper ones stay inside the chapter as
     subheadings.

Usage (dev):  python parse_html.py ../corpora/gutenberg/2000/pg2000-images.html
"""
from __future__ import annotations

import re
import sys
import unicodedata
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path

from lxml import etree, html

PROSE, VERSE, SUBHEAD = "p", "v", "h"


class ParseError(Exception):
    pass


@dataclass
class Para:
    kind: str            # p = prose, v = verse (lines joined by "\n"), h = subheading
    text: str


@dataclass
class Chapter:
    label: str           # "Capítulo II", "Tratado primero", "IV", "Prólogo"
    title: str | None    # "Que trata de la primera salida..." / "Perdido"
    part: str | None     # "Segunda parte del ingenioso caballero..." or None
    paras: list[Para] = field(default_factory=list)
    synthetic: bool = False   # no chapter heading of its own (text before the first chapter)


@dataclass
class Book:
    chapters: list[Chapter]
    heading_mode: str    # "html" (h1-h6) or "text" (headings found in <p>)

    @property
    def chars(self) -> int:
        return sum(len(p.text) for c in self.chapters for p in c.paras)


# --------------------------------------------------------------------- text

def clean(s: str) -> str:
    s = unicodedata.normalize("NFC", s.replace("\xa0", " ").replace("\xad", ""))
    return re.sub(r"[ \t\r\f\v]+", " ", re.sub(r" *\n *", "\n", s)).strip()


def soft(s: str) -> str:
    """Line breaks in the HTML source are just wrapping: only <br> breaks a line."""
    return re.sub(r"\s*\n\s*", " ", s)


def inline_text(el, keep_lines: bool) -> str:
    """Text of an element; <br> becomes a line break (verse) or a space (prose).
    Footnote anchors (<a class="fnanchor">, [12]) and page numbers are dropped."""
    parts: list[str] = []

    def walk(e):
        if isinstance(e.tag, str):
            cls = (e.get("class") or "").lower()
            if e.tag == "br":
                parts.append("\n" if keep_lines else " ")
            elif ("fnanchor" in cls or "pagenum" in cls or "pageno" in cls
                  or e.tag in ("script", "style", "img")):
                pass
            else:
                if e.text:
                    parts.append(soft(e.text))
                for c in e:
                    walk(c)
        if e.tail and e is not el:
            parts.append(soft(e.tail))

    walk(el)
    t = "".join(parts)
    if not keep_lines:
        t = t.replace("\n", " ")
    return clean(t)


# ------------------------------------------------------------- boilerplate

BOILER_RE = re.compile(
    r"project gutenberg|proyecto gutenberg|^\s*(e-?text )?(produced|prepared) by|"
    r"^\s*(this e-?book|transcriber'?s? note|nota del transcriptor)|distributed proofread",
    re.I)
END_RE = re.compile(r"end of (the )?project gutenberg|\*\*\* ?end of|fin del proyecto gutenberg", re.I)


def is_toc(el) -> bool:
    marks = " ".join(el.get(a) or "" for a in ("class", "id", "summary")).lower()
    if re.search(r"\b(toc|contents|indice|índice)\b", marks):
        return True
    if el.tag in ("ul", "ol", "table", "div", "p"):
        text = "".join(el.itertext()).strip()
        links = "".join(t for a in el.iter("a") if a.get("href", "").startswith("#")
                        for t in a.itertext()).strip()
        return bool(text) and len(links) > 0.6 * len(text) and len(el.findall(".//a")) >= 3
    return False


# ------------------------------------------------------------- headings in <p>

ORD = (r"primer[oa]?|segund[oa]|tercer[oa]?|cuart[oa]|quint[oa]|sext[oa]|s[eé]ptim[oa]|"
       r"octav[oa]|noven[oa]|d[eé]cim[oa]|[uú]ltim[oa]|[uú]nic[oa]|undécim[oa]|duodécim[oa]")
NUM = rf"(?:[IVXLCDM]+|\d+|{ORD}|[a-zá-ú]+(?:\s+y\s+[a-zá-ú]+)?)"
CH_WORDS = (r"cap[ií]tulo|tratado|jornada|acto|escena|canto|carta|cuadro|art[ií]culo|"
            r"lecci[oó]n|sermón|sermon|novela|romance|episodio")
PART_WORDS = r"parte|libro|tomo|volumen"
ALONE_WORDS = (r"pr[oó]logo|ep[ií]logo|introducci[oó]n|dedicatoria|pre[aá]mbulo|advertencia|"
               r"al lector|pr[oó]logo al lector|conclusi[oó]n|nota preliminar|personas|"
               r"personajes|dramatis person(?:ae|æ)")
HEAD_RE = re.compile(
    rf"^(?:(?P<part>(?:{NUM}\s+)?(?:{PART_WORDS})(?:\s+{NUM})?)"
    rf"|(?P<ch>(?:{CH_WORDS})(?:\s+{NUM})?)"
    rf"|(?P<alone>{ALONE_WORDS})"
    rf"|(?P<num>[-—–\s]*[IVXLCDM]+[-—–.\s]*|[-—–\s]*\d{{1,3}}[-—–.\s]*))"
    rf"(?:\s*[.:—–-]\s*(?P<rest>.{{2,400}}))?\.?$",
    re.I)


def text_heading(t: str, max_len: int = 220) -> tuple[int, str, str | None] | None:
    """(level, label, title) if a paragraph reads like a heading. Level 1 = part, 2 = chapter."""
    if len(t) > max_len or "\n" in t:
        return None
    m = HEAD_RE.match(t.strip())
    if not m:
        return None
    if m.group("part") and m.group("rest") and len(m.group("rest")) > 80:
        return None                       # "Libro de ..." in running prose
    label = (m.group("part") or m.group("ch") or m.group("alone") or m.group("num")).strip(" -—–.")
    if not label:
        return None
    level = 1 if m.group("part") else 2
    return level, label, m.group("rest")


# ------------------------------------------------------------- block stream

@dataclass
class Block:
    kind: str                 # "h" heading, "p" paragraph
    text: str
    level: int = 0            # heading level (1-6)
    verse: bool = False
    pseudo: tuple | None = None   # text_heading() result for paragraphs


VERSE_CLASS = re.compile(r"verse|poem|poetry|stanza|verso|poesia|poesía", re.I)


def looks_verse(el, text: str) -> bool:
    cls = " ".join((a.get("class") or "") for a in [el, *el.iterancestors()])
    if VERSE_CLASS.search(cls):
        return True
    lines = [l for l in text.split("\n") if l.strip()]
    return len(lines) >= 3 and sum(map(len, lines)) / len(lines) < 55


def blocks_of(root) -> list[Block]:
    out: list[Block] = []
    stop = False

    def walk(el):
        nonlocal stop
        for e in el:
            if stop:
                return
            if not isinstance(e.tag, str):
                continue
            tag = e.tag.lower()
            ident = f"{e.get('id') or ''} {e.get('class') or ''}".lower()
            if ("pg-header" in ident or "pg-footer" in ident or "pg-boilerplate" in ident
                    or "pgheader" in ident or "pgfooter" in ident):
                if "footer" in ident:
                    stop = True
                continue
            if tag in ("script", "style", "head", "img", "hr") or re.search(
                    r"\b(transnote|tnote|tn|footnotes?|legal)\b", ident):
                continue
            if tag == "pre":
                t = "".join(e.itertext())
                if END_RE.search(t) and out:
                    stop = True
                if BOILER_RE.search(t):
                    continue
                txt = clean(t)
                if txt:
                    out.append(Block("p", txt, verse=True))
                continue
            if is_toc(e):
                continue
            if re.fullmatch(r"h[1-6]", tag):
                t = inline_text(e, False)
                if END_RE.search(t):
                    stop = True
                    return
                if t and not BOILER_RE.search(t):
                    out.append(Block("h", t, level=int(tag[1])))
                continue
            if tag == "p" or (tag == "div" and "stanza" in ident):
                raw = inline_text(e, True)
                if END_RE.search(raw):
                    stop = True
                    return
                if not re.search(r"\w", raw) or BOILER_RE.search(raw[:200]):
                    continue
                verse = looks_verse(e, raw)
                t = raw if verse else clean(raw.replace("\n", " "))
                out.append(Block("p", t, verse=verse, pseudo=text_heading(t)))
                continue
            walk(e)

    body = root.find(".//body")
    walk(body if body is not None else root)
    return out


# ------------------------------------------------------------- chapters

def split_label(text: str) -> tuple[str, str | None]:
    """'Capítulo II. Que trata de ...' -> ('Capítulo II', 'Que trata de ...')."""
    th = text_heading(text, max_len=500)
    if th:
        return th[1], th[2]          # also tidies "-IV-" to "IV"
    return text, None


@dataclass
class Group:
    heads: list[tuple[int, str]]       # (level, text)
    body: list[Block]


def group_blocks(blocks: list[Block], use_pseudo: bool) -> tuple[list[Block], list[Group]]:
    """-> (blocks before the first heading, heading groups with the blocks under them)."""
    front: list[Block] = []
    groups: list[Group] = []
    pending_title = False
    for b in blocks:
        head = None
        if b.kind == "h":
            head = (b.level, b.text)
        elif use_pseudo and b.pseudo:
            lvl, label, rest = b.pseudo
            head = (lvl, f"{label}. {rest}" if rest else label)
        if head:
            # Consecutive headings belong together ("-I-" + "Perdido"); which of them
            # is the chapter heading is decided later, once the chapter level is known.
            if groups and not groups[-1].body:
                groups[-1].heads.append(head)
            else:
                groups.append(Group([head], []))
            pending_title = use_pseudo and b.kind == "p"
            continue
        # A short line right after a heading found in text is its title:
        # "Tratado Primero" / "Cuenta Lázaro su vida, y cuyo hijo fue".
        if (pending_title and groups and not groups[-1].body and not b.verse
                and len(b.text) < 160 and not re.search(r"[.!?»:;\"”]$", b.text)):
            groups[-1].heads.append((9, b.text))
            pending_title = False
            continue
        pending_title = False
        (groups[-1].body if groups else front).append(b)
    return front, groups


def chapter_level(groups: list[Group]) -> int:
    counts = Counter()
    for g in groups:
        if g.body:
            for lvl in {l for l, _ in g.heads if l < 9}:
                counts[lvl] += 1
    if not counts:
        raise ParseError("no headings with text under them")
    top = max(counts.values())
    # The shallowest level at least half as common as the most common one: Marianela has
    # "-I-" (h2) and "Perdido" (h3) on every chapter; Don Quijote has 2 h1 parts over 126+
    # h3 chapters; a reader has h3 lessons with more h4 sections inside them.
    return min(l for l, c in counts.items() if c * 2 >= top)


TOC_LABEL = re.compile(r"^(contents|table of contents|[ií]ndice( general)?|tabla de materias)\.?$", re.I)


def tidy_parts(chapters: list[Chapter]) -> None:
    """Keep parts only when they group chapters: at least two parts with two chapters or more
    each. Otherwise the "parts" were title-page lines (a reader's "ALFRED REMY, A.M.")."""
    for c in chapters:
        if c.part and c.part.strip().lower() == c.label.strip().lower():
            c.part = None
    sizes = Counter(c.part for c in chapters if c.part)
    if sum(1 for n in sizes.values() if n >= 2) < 2:
        for c in chapters:
            c.part = None


BACK_RE = re.compile(r"^(obras del (mismo )?autor|otras obras|traducciones de|cat[aá]logo|"
                     r"[ií]ndice|tabla de materias|publicaciones|de venta|notas? del? transcri)", re.I)


def is_title_page(c: Chapter, work_title: str | None) -> bool:
    text = " ".join(p.text for p in c.paras)
    if len(text) > 300:
        return False
    norm = lambda x: re.sub(r"\W+", " ", (x or "").lower()).strip()
    return (bool(re.match(r"(por|by)\b", text.strip(), re.I))
            or (work_title is not None and norm(c.label) == norm(work_title)))


def parse_html_bytes(data: bytes, work_title: str | None = None) -> Book:
    try:
        root = html.document_fromstring(data)
    except (etree.ParserError, ValueError) as e:
        raise ParseError(str(e))
    blocks = blocks_of(root)
    if not blocks:
        raise ParseError("no text")

    front, groups = group_blocks(blocks, use_pseudo=False)
    mode = "html"
    if sum(1 for g in groups if g.body) < 2:
        mode = "text"
        front, groups = group_blocks(blocks, use_pseudo=True)

    chars = lambda bs: sum(len(b.text) for b in bs)
    if sum(1 for g in groups if g.body) < 2:
        # No usable structure: the whole book is one chapter.
        return Book([Chapter(work_title or "Texto", None, None,
                             [Para(VERSE if b.verse else PROSE, b.text) for b in blocks if b.kind == "p"])],
                    "none")

    lvl = chapter_level(groups)
    # Parts ("Primera parte", "Segunda parte") only if part-level headings occur in
    # at least two places; one run of them is a title page ("Marianela", "Benito Pérez Galdós").
    use_parts = sum(1 for g in groups if any(l < lvl for l, _ in g.heads)) >= 2

    chapters: list[Chapter] = []
    if chars(front) > 2000:      # real text before any heading (not a title page)
        chapters.append(Chapter("Inicio", None, None,
                                [Para(VERSE if b.verse else PROSE, b.text) for b in front], True))

    part = None
    for g in groups:
        at = [i for i, (l, _) in enumerate(g.heads) if l == lvl]
        cut = at[-1] if at else len(g.heads)
        parts = [t for l, t in g.heads[:cut] if l < lvl]
        if parts and use_parts:
            part = parts[-1]
        if not g.body:
            continue
        if at:
            # The last chapter-level heading opens the chapter; deeper headings after it
            # are its title; anything before it (title-page lines) is dropped.
            label, title = split_label(g.heads[cut][1])
            extra = [t for l, t in g.heads[cut + 1:] if l > lvl]
            if title is None and extra:
                title = extra.pop(0)
            chapters.append(Chapter(label, title, part, [Para(SUBHEAD, t) for t in extra]))
        elif parts or not chapters:
            # Text under a part heading with no chapter heading: a chapter of its own.
            label = parts[-1] if parts else (work_title or "Texto")
            chapters.append(Chapter(label, None, part, [], True))
            chapters[-1].paras += [Para(SUBHEAD, t) for l, t in g.heads if l > lvl]
        else:
            # Deeper heading inside a chapter: a subheading.
            chapters[-1].paras += [Para(SUBHEAD, t) for _, t in g.heads]
        for b in g.body:
            chapters[-1].paras.append(Para(VERSE if b.verse else PROSE, b.text))

    chapters = [c for c in chapters if any(p.kind != SUBHEAD for p in c.paras)
                and not TOC_LABEL.match(c.label)]
    tidy_parts(chapters)
    # A title page that survived as a chapter: "El ingenioso hidalgo..." / "por Miguel de Cervantes".
    # Also a short run of text before the first chapter heading (title page, imprint).
    size = lambda c: sum(len(p.text) for p in c.paras)
    while len(chapters) > 1 and (is_title_page(chapters[0], work_title)
                                 or (chapters[0].synthetic and size(chapters[0]) < 2000)):
        chapters.pop(0)
    # Publisher's back matter: "Obras del mismo autor", "Traducciones de diversas obras", "Índice".
    while len(chapters) > 1 and BACK_RE.search(chapters[-1].label):
        chapters.pop()
    if not chapters:
        raise ParseError("no chapters")
    return Book(chapters, mode)


def parse_file(path: Path, work_title: str | None = None) -> Book:
    return parse_html_bytes(path.read_bytes(), work_title)


# ------------------------------------------------------------- metadata (RDF)

NS = {
    "rdf": "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
    "dcterms": "http://purl.org/dc/terms/",
    "pgterms": "http://www.gutenberg.org/2009/pgterms/",
    "dcam": "http://purl.org/dc/dcam/",
    "marcrel": "http://id.loc.gov/vocabulary/relators/",   # trl translator, edt editor, ill ...
}


@dataclass
class Agent:
    pg_agent: str        # Gutenberg agent id, e.g. "3821"
    name: str            # as Gutenberg files it: "Pérez Galdós, Benito"
    birth: int | None
    death: int | None
    role: str            # creator / editor / translator ...


@dataclass
class Meta:
    pg_id: int
    title: str
    subtitle: str | None
    languages: list[str]
    authors: list[Agent]
    subjects: list[str]
    issued: str | None
    rights: str | None


def parse_rdf(path: Path) -> Meta:
    root = etree.parse(str(path)).getroot()
    eb = root.find("pgterms:ebook", NS)
    if eb is None:
        raise ParseError("no pgterms:ebook in rdf")
    pg_id = int(eb.get(f"{{{NS['rdf']}}}about").rsplit("/", 1)[1])
    title_raw = eb.findtext("dcterms:title", default="", namespaces=NS)
    lines = [clean(l) for l in title_raw.replace("\r", "").split("\n") if l.strip()]
    title, subtitle = (lines[0] if lines else str(pg_id)), (" ".join(lines[1:]) or None)
    if subtitle is None and ": " in title and len(title) > 60:
        title, subtitle = title.split(": ", 1)

    agents: list[Agent] = []
    for child in eb:
        tag = etree.QName(child).localname
        ns = etree.QName(child).namespace
        role = tag if ns == NS["dcterms"] and tag == "creator" else (
            tag if ns == NS["marcrel"] else None)
        if role is None:
            continue
        for ag in child.iter(f"{{{NS['pgterms']}}}agent"):
            def num(t):
                v = ag.findtext(f"pgterms:{t}", namespaces=NS)
                return int(v) if v and v.lstrip("-").isdigit() else None
            agents.append(Agent(
                pg_agent=ag.get(f"{{{NS['rdf']}}}about", "").rsplit("/", 1)[-1],
                name=clean(ag.findtext("pgterms:name", default="", namespaces=NS)),
                birth=num("birthdate"), death=num("deathdate"),
                role={"creator": "creator", "aut": "creator"}.get(role, role)))

    langs = [v.text for v in eb.iterfind("dcterms:language//rdf:value", NS) if v.text]
    subjects = [clean(v.text) for v in eb.iterfind("dcterms:subject//rdf:value", NS)
                if v.text and not re.fullmatch(r"[A-Z]{1,3}", v.text.strip())]   # LoC classes ("PQ")
    return Meta(pg_id, title, subtitle, langs, agents, subjects,
                eb.findtext("dcterms:issued", namespaces=NS),
                eb.findtext("dcterms:rights", namespaces=NS))


if __name__ == "__main__":
    book = parse_file(Path(sys.argv[1]))
    print(f"mode={book.heading_mode} chapters={len(book.chapters)} chars={book.chars}")
    for c in book.chapters:
        first = next((p.text for p in c.paras if p.kind != SUBHEAD), "")[:60]
        print(f"  [{c.part or '-'}] {c.label} | {c.title or ''} | {len(c.paras)} ¶ | {first}")
