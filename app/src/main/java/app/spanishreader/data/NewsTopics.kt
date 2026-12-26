package app.spanishreader.data

/** What the News section is sorted by. An article can have several, or none (then it is only under All). */
enum class NewsTopic(val id: String, val label: String) {      // id is saved with each article: don't change it
    INTERNATIONAL("international", "International"),
    EUROPE("europe", "Europe"),
    US("us", "United States"),
    LATIN_AMERICA("latin-america", "Latin America"),
    POLITICS("politics", "Politics and society"),
    ECONOMY("economy", "Economy"),
    SCIENCE("science", "Science and technology"),
    HEALTH("health", "Health"),
    ENVIRONMENT("environment", "Environment"),
    CULTURE("culture", "Culture and education"),
}

/** The sites' own labels (Pressenza, Global Voices and SINC), in lower case. */
private val LABELS: Map<String, NewsTopic> = mapOf(
    NewsTopic.INTERNATIONAL to listOf(
        "internacional", "asuntos internacionales", "relaciones internacionales", "africa", "áfrica", "asia",
        "medio oriente", "oceania", "oceanía", "áfrica subsahariana", "asia oriental", "asia del sur",
        "asia central y cáucaso", "medio oriente y norte de áfrica",
    ),
    NewsTopic.EUROPE to listOf("europa", "europa central y oriental", "europa occidental"),
    NewsTopic.US to listOf("estados unidos", "ee.uu", "ee.uu."),
    NewsTopic.LATIN_AMERICA to listOf("sudamérica", "américa central", "latinoamérica", "caribe"),
    NewsTopic.POLITICS to listOf(
        "política", "sociedad", "derechos humanos", "derecho", "gobernabilidad", "elecciones", "protesta",
        "mujer y género", "género y feminismos", "migrantes", "migración e inmigración", "libertad de expresión",
        "paz y desarme", "noviolencia", "guerra y conflicto",
    ),
    NewsTopic.ECONOMY to listOf("economía", "economía y negocios", "trabajo"),
    NewsTopic.SCIENCE to listOf("ciencia", "tecnología", "ciencia y tecnología"),
    NewsTopic.HEALTH to listOf("salud"),
    NewsTopic.ENVIRONMENT to listOf("ecología y medio ambiente", "ambiente", "tierra"),
    NewsTopic.CULTURE to listOf("cultura y medios", "arte y cultura", "cultura", "historia", "educación", "libros", "literatura"),
).flatMap { (topic, labels) -> labels.map { it to topic } }.toMap()

/** Whole words, or their beginnings where a * follows. Spain isn't listed: most of the articles come from there. */
private fun words(list: String) = Regex(
    list.trim().split(Regex("\\s*,\\s*")).joinToString("|", "(?<!\\p{L})(?:", ")(?!\\p{L})") {
        if (it.endsWith("*")) Regex.escape(it.dropLast(1)) + "\\p{L}*" else Regex.escape(it)
    },
)

private val EUROPE_WORDS = words(
    """Europa, europe*, UE, Bruselas, OTAN, Reino Unido, Londres, británic*, Inglaterra, Escocia, Irlanda, Francia, francés, francesa,
    franceses, francesas, París, Alemania, alemán, alemana, alemanes, Berlín, Italia, italian*, Portugal, Grecia, Polonia, polac*,
    Hungría, Rumanía, Bulgaria, Austria, Suiza, Bélgica, Países Bajos, Suecia, Noruega, Finlandia, Dinamarca, Islandia, Serbia,
    Bosnia, Bosnia Herzegovina, Croacia, Kosovo, Albania, Ucrania, ucrani*, Rusia, ruso, rusa, rusos, rusas, Moscú, Bielorrusia, Moldavia""",
)
private val US_WORDS = words(
    """Estados Unidos, EE.UU, EE.UU., EE. UU., EEUU, estadounidense*, Trump, Washington, Casa Blanca, Pentágono, Nueva York, California,
    Texas, Florida, ICE""",
)
private val LATIN_AMERICA_WORDS = words(
    """América Latina, Latinoamérica, latinoamerican*, Sudamérica, Centroamérica, México, mexican*, Guatemala, Honduras, El Salvador,
    Nicaragua, Costa Rica, Panamá, Cuba, cuban*, Haití, República Dominicana, Puerto Rico, Colombia, colombian*, Venezuela, venezolan*,
    Ecuador, ecuatorian*, Perú, peruan*, Bolivia, bolivian*, Chile, chilen*, Argentina, argentin*, Uruguay, Paraguay, Brasil, brasileñ*""",
)
private val WORLD_WORDS = words(
    """ONU, Naciones Unidas, Israel, israelí, israelíes, Palestina, palestin*, Gaza, Cisjordania, Irán, iraní, iraníes, Irak, Siria, Líbano,
    Yemen, Arabia Saudí, Catar, Egipto, Turquía, Afganistán, Pakistán, India, Bangladesh, China, chino, china, chinos, Taiwán, Hong Kong,
    Japón, Corea, Filipinas, Indonesia, Birmania, Myanmar, Australia, África, african*, Sudán, Sudán del Sur, Somalia, Etiopía, Nigeria,
    Kenia, Uganda, Tanzania, Congo, Sudáfrica, Marruecos, Argelia, Libia, Túnez, Senegal, Mali, Burkina Faso, Canadá, Groenlandia""",
)

/** Topics from the site's labels for an article. */
fun topicsOfLabels(labels: List<String>): Set<NewsTopic> = labels.mapNotNull { LABELS[it.trim().lowercase()] }.toSet()

/** Regions named in [text] (a title, with the article's labels or summary). */
fun regionsIn(text: String): Set<NewsTopic> = buildSet {
    if (EUROPE_WORDS.containsMatchIn(text)) add(NewsTopic.EUROPE)
    if (US_WORDS.containsMatchIn(text)) add(NewsTopic.US)
    if (LATIN_AMERICA_WORDS.containsMatchIn(text)) add(NewsTopic.LATIN_AMERICA)
    if (WORLD_WORDS.containsMatchIn(text)) add(NewsTopic.INTERNATIONAL)
}

/** News of Europe, or that ties the United States to another country, is international too. */
fun withInternational(topics: Set<NewsTopic>): Set<NewsTopic> =
    if (NewsTopic.EUROPE in topics || (NewsTopic.US in topics && NewsTopic.LATIN_AMERICA in topics)) topics + NewsTopic.INTERNATIONAL
    else topics
