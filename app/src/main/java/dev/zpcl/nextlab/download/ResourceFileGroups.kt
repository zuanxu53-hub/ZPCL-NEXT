package dev.zpcl.nextlab

/** Resource versions follow PCL's compact filter: show individual versions up to eight, then group by major/minor. */
internal data class ResourceFileGroup(val version: String?, val files: List<CatalogFile>)

internal fun resourceVersionChoices(files: List<CatalogFile>): List<String> {
    val versions = files.flatMap { it.versions }.map(String::trim).filter(String::isNotEmpty).distinct()
        .sortedWith(resourceVersionStringDescending)
    return if (versions.size < 9) versions else versions.map(::resourceVersionFamily).distinct()
}

internal fun resourceVersionFamily(version: String): String {
    val dotted = Regex("""^(\d+\.\d+)(?:\.\d+)?(?:[- ].*)?$""").matchEntire(version)
    if (dotted != null) return dotted.groupValues[1] + ".x"
    if (Regex("""^\d{2}w\d{2}[a-z].*""", RegexOption.IGNORE_CASE).matches(version)) return "快照版"
    return version
}

internal fun groupResourceFiles(files: List<CatalogFile>, selectedFamily: String? = null): List<ResourceFileGroup> {
    val groups = linkedMapOf<String?, MutableList<CatalogFile>>()
    for (file in files) {
        val versions = file.versions.asSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
        val matches = versions.filter { selectedFamily == null || resourceVersionFamily(it) == selectedFamily }
        if (versions.isEmpty()) groups.getOrPut(null, ::mutableListOf).add(file)
        for (version in matches) groups.getOrPut(version, ::mutableListOf).add(file)
    }
    val ordered = groups.keys.filterNotNull().map(::resourceVersionOrder).sortedWith(resourceVersionDescending)
    return ordered.map { ResourceFileGroup(it.label, groups.getValue(it.label)) } +
        listOfNotNull(groups[null]?.let { ResourceFileGroup(null, it) })
}

private val dottedResourceVersion = Regex("""^(\d+(?:\.\d+)+)(?:-?(snapshot|pre|rc)-?(\d+))?$""", RegexOption.IGNORE_CASE)
private val weekResourceVersion = Regex("""^(\d{2})w(\d{2})([a-z].*)$""", RegexOption.IGNORE_CASE)
private data class ResourceVersionOrder(val label: String, val kind: Int, val parts: List<Int>, val stage: Int, val build: Int)

private fun resourceVersionOrder(version: String): ResourceVersionOrder {
    val dotted = dottedResourceVersion.matchEntire(version)
    if (dotted != null) {
        val (base, suffix, number) = dotted.destructured
        val stage = when (suffix.lowercase()) { "snapshot" -> 0; "pre" -> 1; "rc" -> 2; else -> 3 }
        return ResourceVersionOrder(version, 2, base.split('.').map { it.toIntOrNull() ?: 0 }, stage, number.toIntOrNull() ?: 0)
    }
    val week = weekResourceVersion.matchEntire(version)
    if (week != null) {
        val (year, number) = week.destructured
        return ResourceVersionOrder(version, 1, listOf(year.toInt(), number.toInt()), 0, 0)
    }
    return ResourceVersionOrder(version, 0, emptyList(), 0, 0)
}

private val resourceVersionDescending = Comparator<ResourceVersionOrder> { a, b ->
    var result = b.kind.compareTo(a.kind)
    if (result == 0) for (i in 0 until maxOf(a.parts.size, b.parts.size)) {
        result = b.parts.getOrElse(i) { 0 }.compareTo(a.parts.getOrElse(i) { 0 })
        if (result != 0) break
    }
    if (result == 0) result = b.stage.compareTo(a.stage)
    if (result == 0) result = b.build.compareTo(a.build)
    if (result == 0) result = b.label.compareTo(a.label, ignoreCase = true)
    result
}
private val resourceVersionStringDescending = Comparator<String> { a, b ->
    resourceVersionDescending.compare(resourceVersionOrder(a), resourceVersionOrder(b))
}
