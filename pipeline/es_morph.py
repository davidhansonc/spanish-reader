"""
Spanish morphology for the offline dictionary: names the grammatical form of
each inflected word, so the reader can show "dijo: decir, preterite, 3rd
person singular" without asking an AI.

Wiktionary's form lists (es_allforms.csv) say which lemma a form belongs to
but not which slot of the paradigm it fills. For verbs this module conjugates
the lemma itself (regular endings, spelling changes, stem changes and a table
of irregular verbs) and keeps the analyses whose forms Wiktionary also lists.

Also here: fold(), the accent-insensitive lookup key the app must compute the
same way (see Dictionary.kt), and the clitic splitter (dímelo = di + me + lo).
"""
from __future__ import annotations

import itertools
import unicodedata

# ---------------------------------------------------------------- lookup key

_FOLD = str.maketrans("áéíóúüàèìòùâêîôûäëïö", "aeiouuaeiouaeiouaeio")


def fold(word: str) -> str:
    """Lower case, without accents or diaeresis; keeps ñ (año is not ano)."""
    w = unicodedata.normalize("NFC", word).lower()
    return w.translate(_FOLD)


# ---------------------------------------------------------------- accents

_ACCENT = str.maketrans("aeiou", "áéíóú")
_UNACCENT = str.maketrans("áéíóú", "aeiou")
VOWELS = set("aeiouáéíóúü")


def accent_last_vowel(s: str) -> str:
    for i in range(len(s) - 1, -1, -1):
        if s[i] in "aeiou":
            return s[:i] + s[i].translate(_ACCENT) + s[i + 1:]
    return s


def unaccent(s: str) -> str:
    return s.translate(_UNACCENT)


# ---------------------------------------------------------------- slot labels

PERSONS = ["1s", "2s", "3s", "1p", "2p", "3p"]
PERSON_LABEL = {
    "1s": "1st person singular",
    "2s": "2nd person singular (tú)",
    "2sv": "2nd person singular (vos)",
    "3s": "3rd person singular",
    "1p": "1st person plural",
    "2p": "2nd person plural (vosotros)",
    "3p": "3rd person plural",
}
IMP_LABEL = {
    "2s": "tú", "2sv": "vos", "3s": "usted", "1p": "nosotros", "2p": "vosotros", "3p": "ustedes",
}
TENSE_LABEL = {
    "pres": "present indicative",
    "impf": "imperfect indicative",
    "pret": "preterite indicative",
    "fut": "future indicative",
    "cond": "conditional",
    "psub": "present subjunctive",
    "isra": "imperfect subjunctive (-ra)",
    "isse": "imperfect subjunctive (-se)",
    "fsub": "future subjunctive",
}
SLOT_ORDER = (
    ["inf", "ger", "pp_ms", "pp_fs", "pp_mp", "pp_fp"]
    + [f"{t}_{p}" for t in TENSE_LABEL for p in ["1s", "2s", "2sv", "3s", "1p", "2p", "3p"]]
    + [f"imp_{p}" for p in IMP_LABEL]
)
_SLOT_RANK = {s: i for i, s in enumerate(SLOT_ORDER)}


def slot_label(slot: str) -> str:
    if slot == "inf":
        return "infinitive"
    if slot == "ger":
        return "gerund"
    if slot.startswith("pp_"):
        g, n = slot[3], slot[4]
        return f"past participle, {'masculine' if g == 'm' else 'feminine'} {'singular' if n == 's' else 'plural'}"
    tense, person = slot.split("_")
    if tense == "imp":
        return f"imperative ({IMP_LABEL[person]})"
    return f"{TENSE_LABEL[tense]}, {PERSON_LABEL[person]}"


def sort_slots(slots):
    return sorted(set(slots), key=lambda s: _SLOT_RANK.get(s, -1))


# ---------------------------------------------------------------- endings

ENDINGS = {
    "ar": {
        "pres": ["o", "as", "a", "amos", "áis", "an"], "pres_2sv": "ás",
        "impf": ["aba", "abas", "aba", "ábamos", "abais", "aban"],
        "pret": ["é", "aste", "ó", "amos", "asteis", "aron"],
        "psub": ["e", "es", "e", "emos", "éis", "en"], "psub_2sv": "és",
        "imp": {"2s": "a", "2sv": "á", "2p": "ad"},
        "ger": "ando", "pp": "ado",
    },
    "er": {
        "pres": ["o", "es", "e", "emos", "éis", "en"], "pres_2sv": "és",
        "impf": ["ía", "ías", "ía", "íamos", "íais", "ían"],
        "pret": ["í", "iste", "ió", "imos", "isteis", "ieron"],
        "psub": ["a", "as", "a", "amos", "áis", "an"], "psub_2sv": "ás",
        "imp": {"2s": "e", "2sv": "é", "2p": "ed"},
        "ger": "iendo", "pp": "ido",
    },
    "ir": {
        "pres": ["o", "es", "e", "imos", "ís", "en"], "pres_2sv": "ís",
        "impf": ["ía", "ías", "ía", "íamos", "íais", "ían"],
        "pret": ["í", "iste", "ió", "imos", "isteis", "ieron"],
        "psub": ["a", "as", "a", "amos", "áis", "an"], "psub_2sv": "ás",
        "imp": {"2s": "e", "2sv": "í", "2p": "id"},
        "ger": "iendo", "pp": "ido",
    },
}
FUT = ["é", "ás", "á", "emos", "éis", "án"]
COND = ["ía", "ías", "ía", "íamos", "íais", "ían"]
STRONG_PRET = ["e", "iste", "o", "imos", "isteis", "ieron"]

# Positions where the stem is stressed (and so takes e>ie, o>ue, ...).
STRESSED = {"pres_1s", "pres_2s", "pres_3s", "pres_3p",
            "psub_1s", "psub_2s", "psub_3s", "psub_3p",
            "imp_2s", "imp_3s", "imp_3p"}
# -ir verbs with a stem change also raise e>i, o>u here.
RAISED = {"psub_1p", "psub_2p", "pret_3s", "pret_3p", "ger", "imp_1p"}


def _ortho(stem: str, ending: str, cls: str) -> str:
    """Spelling changes at the stem/ending boundary (busqué, venzo, cojo, sigo)."""
    if not ending:
        return stem
    e = ending[0]
    if e in "eé":
        if stem.endswith("gu") and cls == "ar":
            return stem[:-2] + "gü"         # averiguar > averigüé
        if stem.endswith("c") and cls == "ar":
            return stem[:-1] + "qu"         # buscar > busqué
        if stem.endswith("g") and cls == "ar":
            return stem + "u"               # pagar > pagué
        if stem.endswith("z"):
            return stem[:-1] + "c"          # empezar > empecé
    if e in "aoáó" and cls != "ar":
        if stem.endswith("gu"):
            return stem[:-1]                # seguir > sigo
        if stem.endswith("qu"):
            return stem[:-2] + "c"          # delinquir > delinco
        if stem.endswith("c"):
            return stem[:-1] + "z"          # vencer > venzo
        if stem.endswith("g"):
            return stem[:-1] + "j"          # coger > cojo
    return stem


def _change_stem(stem: str, change: str, raise_only: bool) -> str:
    """Apply a stem change to the last vowel of the stem. raise_only: e>i, o>u."""
    pairs = {"ie": ("e", "ie"), "ue": ("o", "ue"), "i": ("e", "i"),
             "u-ue": ("u", "ue"), "i-ie": ("i", "ie"), "o-hue": ("o", "hue"), "e-ye": ("e", "ye")}
    if change not in pairs:
        return stem
    src, dst = pairs[change]
    if raise_only:
        if change in ("ie", "i"):
            src, dst = "e", "i"
        elif change == "ue":
            src, dst = "o", "u"
        else:
            return stem
    i = stem.rfind(src)
    # The changing vowel must be in the last syllable of the stem.
    tail = stem[i + len(src):]
    if tail.endswith(("gu", "qu")):
        tail = tail[:-1]                    # the u of gu/qu is silent: seguir > sigo
    if i < 0 or any(c in VOWELS for c in tail):
        return stem
    if dst in ("hue", "ye") and i != 0:
        return stem
    if src == "e" and dst == "ye":
        return "y" + stem[1:]
    if dst == "hue":
        return "h" + "ue" + stem[1:]
    return stem[:i] + dst + stem[i + len(src):]


def _join(stem: str, ending: str, cls: str, opts: dict, slot: str) -> str:
    """stem + ending with spelling changes, accent shifts and y between vowels."""
    s = _ortho(stem, ending, cls)
    if opts.get("zc") and ending and ending[0] in "aoáó":
        s = stem[:-1] + "zc"                       # conocer > conozco
    if opts.get("acc") and slot in STRESSED:
        s = accent_last_vowel(s) if s[-1] in "iu" else s   # enviar > envío
    if opts.get("y") and ending and ending[0] in "aeoáéó" and slot in STRESSED | {"psub_1p", "psub_2p", "imp_1p"}:
        s = stem + "y"                             # construir > construyo
    silent_u = s.endswith(("gu", "qu"))
    if s and s[-1] in VOWELS and not silent_u and ending.startswith("i") and len(ending) > 1 and ending[1] in "aeoó":
        return s + "y" + ending[1:]                # leer > leyó, construyendo
    if s and s[-1] in "aeo" and ending.startswith("i") and not ending.startswith("ie"):
        return s + "í" + ending[1:]                # leer > leíste, leído
    return s + ending


# ---------------------------------------------------------------- irregulars
# Keys: p1s (1st sg present; the present subjunctive is built from it),
# pret (strong preterite stem), fut (future/conditional stem), pp, imp2s,
# ger, change (stem change), slots (explicit forms, win over everything).
# Verbs made from these with a prefix (deshacer, mantener, predecir) are
# conjugated the same way with the prefix added.

IRREGULAR = {
    "decir": {"p1s": "digo", "pret": "dij", "fut": "dir", "pp": "dicho", "imp2s": "di", "change": "i"},
    "hacer": {"p1s": "hago", "pret": "hic", "fut": "har", "pp": "hecho", "imp2s": "haz",
              "slots": {"pret_3s": "hizo"}},
    "facer": {"p1s": "fago", "pret": "fic", "fut": "far", "pp": "fecho", "imp2s": "faz",
              "slots": {"pret_3s": "fizo"}},      # old hacer; satisfacer
    "tener": {"p1s": "tengo", "pret": "tuv", "fut": "tendr", "imp2s": "ten", "change": "ie"},
    "venir": {"p1s": "vengo", "pret": "vin", "fut": "vendr", "imp2s": "ven", "change": "ie"},
    "poner": {"p1s": "pongo", "pret": "pus", "fut": "pondr", "pp": "puesto", "imp2s": "pon"},
    "salir": {"p1s": "salgo", "fut": "saldr", "imp2s": "sal"},
    "valer": {"p1s": "valgo", "fut": "valdr"},
    "poder": {"pret": "pud", "fut": "podr", "change": "ue", "ger": "pudiendo"},
    "querer": {"pret": "quis", "fut": "querr", "change": "ie"},
    "saber": {"p1s": "sé", "psub": "sep", "pret": "sup", "fut": "sabr"},
    "caber": {"p1s": "quepo", "pret": "cup", "fut": "cabr"},
    "traer": {"p1s": "traigo", "pret": "traj"},
    "caer": {"p1s": "caigo"},
    "oír": {"p1s": "oigo", "slots": {"pres_2s": "oyes", "pres_3s": "oye", "pres_3p": "oyen", "imp_2s": "oye"}},
    "andar": {"pret": "anduv"},
    "conducir": {"zc": True, "pret": "conduj"},   # and every other -ducir verb
    "morir": {"pp": "muerto", "change": "ue"},
    "volver": {"pp": "vuelto", "change": "ue"},
    "escribir": {"pp": "escrito"},
    "abrir": {"pp": "abierto"},
    "cubrir": {"pp": "cubierto"},
    "romper": {"pp": "roto"},
    "solver": {"pp": "suelto", "change": "ue"},
    "imprimir": {"pp": "impreso"},
    "freír": {"pp": "frito", "change": "i"},
    "reír": {"change": "i", "slots": {
        "pres_1s": "río", "pres_2s": "ríes", "pres_3s": "ríe", "pres_3p": "ríen", "imp_2s": "ríe",
        "pret_3s": ("rio", "rió"), "pret_3p": "rieron", "ger": "riendo",
        "psub_1s": "ría", "psub_2s": "rías", "psub_3s": "ría", "psub_1p": "riamos", "psub_2p": ("riais", "riáis"),
        "psub_3p": "rían", "imp_3s": "ría", "imp_1p": "riamos", "imp_3p": "rían"}},
    "ver": {"p1s": "veo", "pp": "visto", "pret": "v", "imp2s": "ve", "slots": {
        "pres_2s": "ves", "pres_2sv": "ves", "pres_3s": "ve", "pres_3p": "ven",
        "impf_1s": "veía", "impf_2s": "veías", "impf_3s": "veía", "impf_1p": "veíamos", "impf_2p": "veíais",
        "impf_3p": "veían", "pret_1s": "vi", "pret_3s": "vio", "pres_2p": "veis"}},
    "dar": {"pret": "d", "slots": {
        "pres_1s": "doy", "pres_2p": "dais", "pret_1s": "di", "pret_3s": "dio",
        "psub_1s": "dé", "psub_3s": "dé", "psub_2p": "deis", "imp_3s": "dé"}},
    "estar": {"pret": "estuv", "slots": {
        "pres_1s": "estoy", "pres_2s": "estás", "pres_3s": "está", "pres_3p": "están",
        "psub_1s": "esté", "psub_2s": "estés", "psub_3s": "esté", "psub_3p": "estén",
        "imp_2s": "está", "imp_3s": "esté", "imp_3p": "estén"}},
    "haber": {"p1s": "he", "psub": "hay", "pret": "hub", "fut": "habr", "imp2s": "he", "slots": {
        "pres_2s": "has", "pres_3s": "ha", "pres_1p": "hemos", "pres_3p": "han"},
        "extra": {"hay": "impersonal present indicative (there is, there are)"}},
    "ser": {"psub": "se", "fut": "ser", "pp": "sido", "imp2s": "sé", "slots": {
        "pres_1s": "soy", "pres_2s": "eres", "pres_2sv": "sos", "pres_3s": "es", "pres_1p": "somos",
        "pres_2p": "sois", "pres_3p": "son",
        "impf_1s": "era", "impf_2s": "eras", "impf_3s": "era", "impf_1p": "éramos", "impf_2p": "erais",
        "impf_3p": "eran", "imp_2p": "sed"}, "pret_full": "fu"},
    "ir": {"psub": "vay", "fut": "ir", "imp2s": "ve", "ger": "yendo", "slots": {
        "pres_1s": "voy", "pres_2s": "vas", "pres_2sv": "vas", "pres_3s": "va", "pres_1p": "vamos",
        "pres_2p": "vais", "pres_3p": "van",
        "impf_1s": "iba", "impf_2s": "ibas", "impf_3s": "iba", "impf_1p": "íbamos", "impf_2p": "ibais",
        "impf_3p": "iban", "imp_2p": "id", "imp_1p": "vamos"}, "pret_full": "fu"},
}
# Base verbs whose prefixed forms don't share the irregularity.
# Short bases that end many unrelated verbs (mover, atrever): only these prefixes.
_ONLY_PREFIXES = {"ver": ("pre", "entre", "re", "tras"), "oír": ("des", "entre", "tras"), "saber": ("re",)}
_NO_PREFIX = {"ir", "ser", "dar", "andar", "estar", "haber", "caber", "romper"}


def irregular_spec(lemma: str):
    """The irregular pattern for lemma and the prefix it was found under."""
    if lemma in IRREGULAR:
        return IRREGULAR[lemma], ""
    if lemma.endswith("ducir"):
        spec = IRREGULAR["conducir"]
        return {**spec, "pret": lemma[:-3] + "j"}, ""
    for base, spec in sorted(IRREGULAR.items(), key=lambda kv: -len(kv[0])):
        if base in _NO_PREFIX or not lemma.endswith(base) or len(lemma) == len(base):
            continue
        if base in _ONLY_PREFIXES and lemma[: -len(base)] not in _ONLY_PREFIXES[base]:
            continue
        return spec, lemma[: -len(base)]
    return None, ""


def _many(f):
    return (f,) if isinstance(f, str) else tuple(f)


def _prefixed(spec: dict, prefix: str) -> dict:
    if not prefix:
        return spec
    out = {}
    for k, v in spec.items():
        if k in ("p1s", "psub", "pret", "fut", "pp", "imp2s", "ger", "pret_full"):
            out[k] = prefix + v
        elif k == "slots":
            out[k] = {s: tuple(prefix + x for x in _many(f)) for s, f in v.items()}
        elif k == "extra":
            continue
        else:
            out[k] = v
    return out


# ---------------------------------------------------------------- conjugation

def conjugate(lemma: str, opts: dict | None = None) -> dict[str, set[str]]:
    """Paradigm of lemma: slot -> set of forms. Reflexive -se is stripped first."""
    opts = dict(opts or {})
    if lemma.endswith("se") and len(lemma) > 4:
        lemma = lemma[:-2]
    accented_inf = lemma
    lemma = lemma.replace("ír", "ir")
    cls = lemma[-2:]
    if cls not in ENDINGS:
        return {}
    stem = lemma[:-2]
    spec, prefix = irregular_spec(accented_inf)
    spec = _prefixed(spec or {}, prefix)
    change = opts.get("change", spec.get("change", ""))
    if spec.get("zc"):
        opts["zc"] = True
    E = ENDINGS[cls]
    out: dict[str, set[str]] = {}

    def put(slot, form):
        out.setdefault(slot, set()).add(form)

    def stem_for(slot):
        if change and slot in STRESSED:
            return _change_stem(stem, change, raise_only=False)
        if change and cls == "ir" and slot in RAISED:
            return _change_stem(stem, change, raise_only=True)
        return stem

    put("inf", accented_inf)
    put("ger", spec.get("ger") or _join(stem_for("ger"), E["ger"], cls, opts, "ger"))
    pp = spec.get("pp") or _join(stem, E["pp"], cls, opts, "pp")
    for g, n, suf in (("m", "s", "o"), ("f", "s", "a"), ("m", "p", "os"), ("f", "p", "as")):
        put(f"pp_{g}{n}", pp[:-1] + suf)

    for p, e in zip(PERSONS, E["pres"]):
        put(f"pres_{p}", _join(stem_for(f"pres_{p}"), e, cls, opts, f"pres_{p}"))
    put("pres_2sv", _join(stem, E["pres_2sv"], cls, opts, "pres_2sv"))
    if spec.get("p1s"):
        out["pres_1s"] = {spec["p1s"]}
    for p, e in zip(PERSONS, E["impf"]):
        put(f"impf_{p}", _join(stem, e, cls, opts, f"impf_{p}"))

    # preterite, and the subjunctives built on its 3rd plural
    if spec.get("pret_full"):          # ser / ir: fui, fuiste, fue ...
        f = spec["pret_full"]
        for p, e in zip(PERSONS, ["i", "iste", "e", "imos", "isteis", "eron"]):
            put(f"pret_{p}", f + e)
    elif spec.get("pret"):
        s = spec["pret"]
        for p, e in zip(PERSONS, STRONG_PRET):
            if p == "3p" and s.endswith("j"):
                e = "eron"
            put(f"pret_{p}", s + e)
    else:
        for p, e in zip(PERSONS, E["pret"]):
            put(f"pret_{p}", _join(stem_for(f"pret_{p}"), e, cls, opts, f"pret_{p}"))
    for s_, f in spec.get("slots", {}).items():
        if s_.startswith("pret_"):
            out[s_] = set(_many(f))
    for p3 in sorted(out["pret_3p"]):
        base = p3[:-3]                     # dije-ron, habla-ron, pidie-ron
        for tense, ends in (("isra", ["ra", "ras", "ra", "ramos", "rais", "ran"]),
                            ("isse", ["se", "ses", "se", "semos", "seis", "sen"]),
                            ("fsub", ["re", "res", "re", "remos", "reis", "ren"])):
            for p, e in zip(PERSONS, ends):
                put(f"{tense}_{p}", (accent_last_vowel(base) if p == "1p" else base) + e)

    fut = spec.get("fut") or lemma
    for p, e in zip(PERSONS, FUT):
        put(f"fut_{p}", fut + e)
    for p, e in zip(PERSONS, COND):
        put(f"cond_{p}", fut + e)

    # present subjunctive: from the 1st singular present when it is irregular
    psub_stem = spec.get("psub") or (spec["p1s"][:-1] if spec.get("p1s", "").endswith("o") else None)
    for p, e in zip(PERSONS, E["psub"]):
        slot = f"psub_{p}"
        if psub_stem:
            put(slot, psub_stem + e)
        else:
            put(slot, _join(stem_for(slot), e, cls, opts, slot))
    put("psub_2sv", (psub_stem + E["psub_2sv"]) if psub_stem else
        _join(stem_for("psub_1p"), E["psub_2sv"], cls, opts, "psub_2sv"))

    # imperative: tú/vos/vosotros own forms, the rest from the subjunctive
    put("imp_2s", spec.get("imp2s") or _join(stem_for("imp_2s"), E["imp"]["2s"], cls, opts, "imp_2s"))
    put("imp_2sv", _join(stem, E["imp"]["2sv"], cls, opts, "imp_2sv"))
    put("imp_2p", _join(stem, E["imp"]["2p"], cls, opts, "imp_2p") if lemma != "ir" else "id")
    for p in ("3s", "1p", "3p"):
        out[f"imp_{p}"] = set(out[f"psub_{p}"])

    for s_, f in spec.get("slots", {}).items():
        out[s_] = set(_many(f))
    if lemma == "ser":
        out["pret_3s"] = {"fue"}
        out["pret_1s"] = {"fui"}
    if lemma == "ir":
        out["pret_3s"] = {"fue"}
        out["pret_1s"] = {"fui"}
    return out


CHANGES = ["", "ie", "ue", "i", "u-ue", "i-ie", "o-hue", "e-ye"]


def analyze_verb(lemma: str, forms: set[str]) -> tuple[dict[str, list[str]], dict[str, list[str]]]:
    """
    Name the slot of each of a verb's forms. `forms` is Wiktionary's list of
    the verb's forms. Tries each stem-change pattern and spelling option and
    keeps the paradigm that explains most of the listed forms. Returns
    (form -> slots for the listed forms it could place,
     form -> slots for every form of that paradigm, listed or not).
    """
    base = lemma[:-2] if lemma.endswith("se") and len(lemma) > 4 else lemma
    stem = base[:-2]
    opt_sets = [{}]
    if stem and stem[-1] in "iu":
        opt_sets.append({"acc": True})
    if stem.endswith("c") and len(stem) > 1 and stem[-2] in VOWELS and base[-2:] in ("er", "ir"):
        opt_sets.append({"zc": True})
    if base.endswith("uir") and not base.endswith(("guir", "quir")):
        opt_sets = [dict(o, y=True) for o in opt_sets]
    spec, _ = irregular_spec(base)
    changes = [spec["change"]] if spec and "change" in spec else CHANGES

    scored = []
    for change, o in itertools.product(changes, opt_sets):
        para = conjugate(base, dict(o, change=change))
        if not para:
            return {}, {}
        scored.append((sum(1 for fs in para.values() for f in fs if f in forms), len(scored), para))
    scored.sort(key=lambda t: (-t[0], t[1]))
    every: dict[str, list[str]] = {}
    for slot, fs in scored[0][2].items():
        for f in fs:
            every.setdefault(f, []).append(slot)
    # Verbs conjugated both ways (templar: templo and tiemplo): listed forms the
    # best paradigm misses take their slot from the next best that has them.
    for _, _, para in scored[1:]:
        extra: dict[str, list[str]] = {}
        for slot, fs in para.items():
            for f in fs:
                if f in forms and f not in every:
                    extra.setdefault(f, []).append(slot)
        every.update(extra)
    if spec and spec.get("extra"):
        for f, label in spec["extra"].items():
            every.setdefault(f, []).append("extra:" + label)
    every = {f: sort_slots(s) for f, s in every.items()}
    return {f: s for f, s in every.items() if f in forms}, every


def verb_tags(slots: list[str]) -> str:
    """Readable analyses joined by '; '."""
    return "; ".join(s[6:] if s.startswith("extra:") else slot_label(s) for s in slots)


# ---------------------------------------------------------------- nouns, adjectives

def nominal_tags(form: str, lemma: str, pos: str) -> str:
    if pos not in ("n", "adj", "art", "determiner", "num") or form == lemma:
        return ""
    plural = form.endswith("s") and not lemma.endswith("s")
    if pos == "n":
        if lemma.endswith("o") and form.rstrip("s").endswith("a"):
            return "feminine plural" if plural else "feminine"
        return "plural" if plural else ""
    if form.endswith(("a", "as")) and not lemma.endswith("a"):
        return "feminine plural" if plural else "feminine singular"
    if form.endswith(("o", "os")):
        return "masculine plural" if plural else "masculine singular"
    return "plural" if plural else ""


# ---------------------------------------------------------------- clitics

CLITICS = ["me", "te", "se", "nos", "os", "lo", "la", "le", "los", "las", "les"]


def split_clitics(word: str) -> list[tuple[str, list[str]]]:
    """
    Ways to read word as a verb form plus attached pronouns, fewest pronouns
    first: dímelo -> ("díme", ["lo"]), ("dime", ["lo"]), ("dí", ["me", "lo"]),
    ("di", ["me", "lo"]). Candidates drop the written accent (it marks stress
    the bare form doesn't need) and restore the s/d that Spanish drops before
    nos/os/se (vámonos, sentaos, digámoselo). The caller keeps the first
    candidate that is a known verb form. Dictionary.kt splits the same way.
    """
    out = []

    def rec(stem, tail):
        for c in CLITICS:
            if stem.endswith(c) and len(stem) > len(c) + 1:
                s = stem[: -len(c)]
                t = [c] + tail
                if len(t) <= 3:
                    for cand in _bases(s, c):
                        out.append((cand, t))
                    rec(s, t)

    rec(word, [])
    return out


def _bases(s: str, clitic: str) -> list[str]:
    cands = [s, unaccent(s)] if any(ch in "áéíóú" for ch in s) else [s]
    if clitic == "os" and s and s[-1] in "aei":
        cands += [c + "d" for c in list(cands)]        # sentaos > sentad
    elif s and s[-1] in "aeio" and not any(ch in "áéíóú" for ch in s):
        cands.append(accent_last_vowel(s))             # decime > decí (vos), volviose > volvió
    if clitic in ("nos", "os", "se") and s.endswith("mo"):
        cands += [c + "s" for c in list(cands)]        # vámonos > vamos, digámoselo > digamos
    if clitic == "os" and s.endswith("í"):
        cands.append(unaccent(s) + "d")                # idos > id, vestíos > vestid
    return list(dict.fromkeys(cands))


# Older verb endings and spellings missing from Wiktionary's form lists:
# vosotros -stes/-ades/-edes (Golden Age), -rle written -lle (hacelle).
# Tried in order, only when a word isn't found as written.
ARCHAIC_ENDINGS = [
    ("stes", "steis"),   # seguistes > seguisteis
    ("redes", "reis"),   # tratáredes > tratareis
    ("rades", "rais"),
    ("ades", "áis"),     # amades > amáis
    ("edes", "éis"),     # tenedes > tenéis
    ("ides", "ís"),      # salides > salís
    ("llos", "rlos"),    # hacellos > hacerlos
    ("llas", "rlas"),
    ("lles", "rles"),
    ("llo", "rlo"),
    ("lla", "rla"),
    ("lle", "rle"),      # hacelle > hacerle
]


def archaic_respellings(word: str) -> list[str]:
    """Modern spellings to try for an old verb form (Dictionary.kt has the same list)."""
    return [word[: -len(old)] + new for old, new in ARCHAIC_ENDINGS
            if word.endswith(old) and len(word) > len(old) + 2]


# ---------------------------------------------------------------- regular nominal forms

def regular_plural(word: str) -> str:
    if word[-1] in "aeiouáéó":
        return word + "s"
    if word.endswith("z"):
        return word[:-1] + "ces"
    last_accent = {"á": "a", "é": "e", "í": "i", "ó": "o", "ú": "u"}
    # canción > canciones: the written accent goes when a syllable is added.
    if len(word) > 2 and word[-2] in last_accent and word[-1] in "nsl":
        word = word[:-2] + last_accent[word[-2]] + word[-1]
    return word + "es"


def regular_nominal_forms(lemma: str, pos: str) -> dict[str, str]:
    """form -> tags for a noun or adjective whose forms Wiktionary doesn't list (bueno)."""
    if not lemma or not lemma.isalpha() or not lemma.islower():
        return {}
    out = {regular_plural(lemma): "plural" if pos == "n" else "masculine plural"}
    if pos == "adj" and lemma.endswith("o"):
        out = {lemma[:-1] + "os": "masculine plural", lemma[:-1] + "a": "feminine singular",
               lemma[:-1] + "as": "feminine plural"}
    elif pos == "adj":
        out = {regular_plural(lemma): "plural"}
    return out
