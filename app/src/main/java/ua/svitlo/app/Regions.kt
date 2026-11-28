package ua.svitlo.app

internal enum class Language(val tag: String, val label: String) {
    Ukrainian("uk", "Українська"),
    Russian("ru", "Русский"),
    English("en", "English");

    companion object {
        fun from(tag: String?) = entries.firstOrNull { it.tag == tag } ?: Ukrainian
    }
}

internal data class GridOperator(
    val id: String,
    val ukrainian: String,
    val english: String,
    val website: String?,
    val mirrorId: String? = null,
    val groups: List<String> = emptyList(),
    val pulseId: String? = id,
) {
    fun name(language: Language) = if (language == Language.English) english else ukrainian
    val addressDirectory get() = when (id) {
        "dtek-dnem" -> YasnoArea(3, 301, true)
        "dtek-kem" -> YasnoArea(25, 902, false)
        else -> null
    }

    fun allowsGroup(value: String) = addressDirectory == null && ValidQueue.matches(value)
}

internal data class Region(
    val id: String,
    val ukrainian: String,
    val russian: String,
    val english: String,
    val operators: List<GridOperator>,
) {
    val pulseSlug: String get() = if (id == "kyiv-city") id else "$id-oblast"

    fun name(language: Language): String = when (language) {
        Language.Ukrainian -> ukrainian
        Language.Russian -> russian
        Language.English -> english
    }

    fun shortName(language: Language): String = name(language)
        .replace(" область", " обл.")
        .removeSuffix(" Oblast")
}

internal object Regions {
    private val subgroups = (1..6).flatMap { listOf("$it.1", "$it.2") }

    private fun operator(
        id: String,
        ukrainian: String,
        english: String,
        website: String,
        mirrorId: String? = null,
        groups: List<String> = subgroups,
        pulseId: String? = id,
    ) = GridOperator(id, ukrainian, english, website, mirrorId, groups, pulseId)

    val all = listOf(
        Region("kyiv-city", "Київ", "Киев", "Kyiv City", listOf(
            operator("dtek-kem", "ДТЕК Київські електромережі", "DTEK Kyiv Electric Networks",
                "https://www.dtek-kem.com.ua/ua/shutdowns", "kyiv-city", groups = emptyList()),
        )),
        Region("vinnytsia", "Вінницька область", "Винницкая область", "Vinnytsia Oblast", listOf(
            operator("vinnytsiaoblenergo", "Вінницяобленерго", "Vinnytsiaoblenergo",
                "https://www.voe.com.ua/disconnection/detailed", "vinnytsia"),
        )),
        Region("volyn", "Волинська область", "Волынская область", "Volyn Oblast", listOf(
            operator("volynoblenergo", "Волиньобленерго", "Volynoblenergo",
                "https://energy.volyn.ua/spozhyvacham/perervy-u-elektropostachanni/hrafik-vidkliuchen/", "volyn"),
        )),
        Region("dnipropetrovsk", "Дніпропетровська область", "Днепропетровская область", "Dnipropetrovsk Oblast", listOf(
            operator("dtek-dnem", "ДТЕК Дніпровські електромережі", "DTEK Dnipro Electric Networks",
                "https://www.dtek-dnem.com.ua/ua/shutdowns", "dnipropetrovsk", groups = emptyList()),
            operator("cek", "Центральна енергетична компанія (ЦЕК)", "Central Energy Company (CEK)",
                "https://cek.dp.ua/index.php/cpojivaham/vidkliuchennia.html", "dnipropetrovsk-cek",
                pulseId = "cek-dnipro"),
        )),
        Region("donetsk", "Донецька область", "Донецкая область", "Donetsk Oblast", listOf(
            operator("dtek-dem", "ДТЕК Донецькі електромережі", "DTEK Donetsk Electric Networks",
                "https://www.dtek-dem.com.ua/ua/shutdowns", groups = emptyList()),
        )),
        Region("zhytomyr", "Житомирська область", "Житомирская область", "Zhytomyr Oblast", listOf(
            operator("zhytomyroblenergo", "Житомиробленерго", "Zhytomyroblenergo",
                "https://www.ztoe.com.ua/unhooking-search.php", "zhytomyr"),
        )),
        Region("zakarpattia", "Закарпатська область", "Закарпатская область", "Zakarpattia Oblast", listOf(
            operator("zakarpattiaoblenergo", "Закарпаттяобленерго", "Zakarpattiaoblenergo",
                "https://zakarpat.energy/customers/break-in-electricity-supply/schedule/", "zakarpattia"),
        )),
        Region("zaporizhzhia", "Запорізька область", "Запорожская область", "Zaporizhzhia Oblast", listOf(
            operator("zaporizhzhiaoblenergo", "Запоріжжяобленерго", "Zaporizhzhiaoblenergo",
                "https://www.zoe.com.ua/outage/", "zaporizhzhia"),
        )),
        Region("ivano-frankivsk", "Івано-Франківська область", "Ивано-Франковская область", "Ivano-Frankivsk Oblast", listOf(
            operator("prykarpattiaoblenergo", "Прикарпаттяобленерго", "Prykarpattiaoblenergo",
                "https://svitlo.oe.if.ua", "ivano-frankivsk"),
        )),
        Region("kyiv", "Київська область", "Киевская область", "Kyiv Oblast", listOf(
            operator("dtek-krem", "ДТЕК Київські регіональні електромережі", "DTEK Kyiv Regional Electric Networks",
                "https://www.dtek-krem.com.ua/ua/shutdowns", "kyiv"),
        )),
        Region("kirovohrad", "Кіровоградська область", "Кировоградская область", "Kirovohrad Oblast", listOf(
            operator("kirovohradoblenergo", "Кіровоградобленерго", "Kirovohradoblenergo",
                "https://kiroe.com.ua/electricity-blackout", "kirovohrad"),
        )),
        Region("luhansk", "Луганська область", "Луганская область", "Luhansk Oblast", listOf(
            GridOperator("leo", "Луганське енергетичне об’єднання", "Luhansk Energy Association", null, pulseId = null),
        )),
        Region("lviv", "Львівська область", "Львовская область", "Lviv Oblast", listOf(
            operator("lvivoblenergo", "Львівобленерго", "Lvivoblenergo",
                "https://poweroff.loe.lviv.ua/", "lviv"),
        )),
        Region("mykolaiv", "Миколаївська область", "Николаевская область", "Mykolaiv Oblast", listOf(
            operator("mykolaivoblenergo", "Миколаївобленерго", "Mykolaivoblenergo",
                "https://off.energy.mk.ua/", "mykolaiv"),
        )),
        Region("odesa", "Одеська область", "Одесская область", "Odesa Oblast", listOf(
            operator("dtek-oem", "ДТЕК Одеські електромережі", "DTEK Odesa Electric Networks",
                "https://www.dtek-oem.com.ua/ua/shutdowns", "odesa"),
        )),
        Region("poltava", "Полтавська область", "Полтавская область", "Poltava Oblast", listOf(
            operator("poltavaoblenergo", "Полтаваобленерго", "Poltavaoblenergo",
                "https://www.poe.pl.ua/disconnection/hrafik-pohodynnoho-vidkliuchennia-elektroenerhii/", "poltava"),
        )),
        Region("rivne", "Рівненська область", "Ровненская область", "Rivne Oblast", listOf(
            operator("rivneoblenergo", "Рівнеобленерго", "Rivneoblenergo",
                "https://www.roe.vsei.ua/disconnections", "rivne"),
        )),
        Region("sumy", "Сумська область", "Сумская область", "Sumy Oblast", listOf(
            operator("sumyoblenergo", "Сумиобленерго", "Sumyoblenergo",
                "https://www.soe.com.ua/consumers/shutdowns", "sumy"),
        )),
        Region("ternopil", "Тернопільська область", "Тернопольская область", "Ternopil Oblast", listOf(
            operator("ternopiloblenergo", "Тернопільобленерго", "Ternopiloblenergo",
                "https://poweron.toe.com.ua/", "ternopil"),
        )),
        Region("kharkiv", "Харківська область", "Харьковская область", "Kharkiv Oblast", listOf(
            operator("kharkivoblenergo", "Харківобленерго", "Kharkivoblenergo",
                "https://www.oblenergo.kharkov.ua/getinfoingao", "kharkiv"),
        )),
        Region("kherson", "Херсонська область", "Херсонская область", "Kherson Oblast", listOf(
            operator("khersonoblenergo", "Херсонобленерго", "Khersonoblenergo",
                "https://ksoe.com.ua/consumers/", groups = emptyList()),
        )),
        Region("khmelnytskyi", "Хмельницька область", "Хмельницкая область", "Khmelnytskyi Oblast", listOf(
            operator("khmelnytskoblenergo", "Хмельницькобленерго", "Khmelnytskoblenergo",
                "https://hoe.com.ua/page/pogodinni-vidkljuchennja", "khmelnytskyi"),
        )),
        Region("cherkasy", "Черкаська область", "Черкасская область", "Cherkasy Oblast", listOf(
            operator("cherkasyoblenergo", "Черкасиобленерго", "Cherkasyoblenergo",
                "https://www.cherkasyoblenergo.com/off", "cherkasy"),
        )),
        Region("chernivtsi", "Чернівецька область", "Черновицкая область", "Chernivtsi Oblast", listOf(
            operator("chernivtsioblenergo", "Чернівціобленерго", "Chernivtsioblenergo",
                "https://oblenergo.cv.ua/shutdowns/", "chernivtsi"),
        )),
        Region("chernihiv", "Чернігівська область", "Черниговская область", "Chernihiv Oblast", listOf(
            operator("chernihivoblenergo", "Чернігівобленерго", "Chernihivoblenergo",
                "https://chernihivoblenergo.com.ua/blackouts", "chernihiv"),
        )),
    )

    fun find(id: String?) = all.firstOrNull { it.id == id }
}
