import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.maven.MavenModule
import org.gradle.maven.MavenPomArtifact
import org.w3c.dom.Element

/*
 * The data of the app's open-source licences page, made at build time from what the APK really
 * holds: every module of the variant's runtime classpath, with the licences its Maven POM names
 * (its parents' where it names none) and the licence and notice files its archive carries, and the
 * components bundled as assets, which bundled-components.json names.
 *
 * The page reads it from the assets, which R8 neither shrinks nor renames.
 */

/** A module's POM, and the POMs it inherits from, as far as the licences page needs them. */
private class Pom(
    val name: String?,
    val url: String?,
    val organization: String?,
    val licenses: List<Map<String, String?>>,
    val parent: Triple<String, String, String>?,
)

private fun parsePom(file: File): Pom {
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        // A POM is data; nothing it points to is fetched.
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }
    val root = factory.newDocumentBuilder().parse(file).documentElement
    fun Element.child(tag: String): Element? {
        val nodes = childNodes
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element && node.tagName == tag) return node
        }
        return null
    }
    fun Element.text(tag: String): String? = child(tag)?.textContent?.trim()?.takeIf { it.isNotEmpty() && "\${" !in it }
    val licenses = root.child("licenses")?.childNodes?.let { nodes ->
        (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }.filter { it.tagName == "license" }.map {
            mapOf("name" to it.text("name"), "url" to it.text("url"))
        }
    }.orEmpty()
    val parent = root.child("parent")?.let { p ->
        val group = p.text("groupId")
        val artifact = p.text("artifactId")
        val version = p.text("version")
        if (group != null && artifact != null && version != null) Triple(group, artifact, version) else null
    }
    return Pom(
        name = root.text("name"),
        url = root.text("url"),
        organization = root.child("organization")?.text("name"),
        licenses = licenses,
        parent = parent,
    )
}

/**
 * What the POMs of the modules in [configuration] say of them, as JSON: a list of objects with
 * `id` (group:artifact:version), `name`, `url`, `organization` and `licenses` ({name, url}).
 * Licences and the rest that a POM leaves out are taken from its parent POMs.
 *
 * Read while the build is configured: the configuration cache keeps the result.
 */
fun Project.pomFacts(configuration: Configuration): Provider<String> {
    val dependencyHandler = dependencies
    // A plain provider: worked out once, when the configuration cache is stored, and kept as its value.
    return provider {
        val resolved = configuration.incoming.artifacts.artifacts
        val modules = resolved.mapNotNull { it.id.componentIdentifier as? ModuleComponentIdentifier }.distinctBy { it.displayName }
        val poms = HashMap<String, Pom?>()
        fun fetch(coordinates: List<Triple<String, String, String>>) {
            val wanted = coordinates.filter { "${it.first}:${it.second}:${it.third}" !in poms }
            if (wanted.isEmpty()) return
            val query = dependencyHandler.createArtifactResolutionQuery()
            wanted.forEach { query.forModule(it.first, it.second, it.third) }
            val result = query.withArtifacts(MavenModule::class.java, MavenPomArtifact::class.java).execute()
            wanted.forEach { poms["${it.first}:${it.second}:${it.third}"] = null }
            for (component in result.resolvedComponents) {
                val id = component.id as? ModuleComponentIdentifier ?: continue
                val file = component.getArtifacts(MavenPomArtifact::class.java).filterIsInstance<ResolvedArtifactResult>().firstOrNull()?.file
                poms["${id.group}:${id.module}:${id.version}"] = file?.let(::parsePom)
            }
        }
        fetch(modules.map { Triple(it.group, it.module, it.version) })
        // Parents, then theirs, until every chain ends.
        while (true) {
            val parents = poms.values.mapNotNull { it?.parent }.filter { "${it.first}:${it.second}:${it.third}" !in poms }.distinct()
            if (parents.isEmpty()) break
            fetch(parents)
        }
        fun <T> inherited(start: Pom?, pick: (Pom) -> T?): T? {
            var pom = start
            var depth = 0
            while (pom != null && depth++ < 20) {
                pick(pom)?.let { return it }
                pom = pom.parent?.let { poms["${it.first}:${it.second}:${it.third}"] }
            }
            return null
        }
        val facts = modules.map { module ->
            val pom = poms["${module.group}:${module.module}:${module.version}"]
            mapOf(
                "id" to module.displayName,
                "name" to pom?.name,
                "url" to inherited(pom) { it.url },
                "organization" to inherited(pom) { it.organization },
                "licenses" to (inherited(pom) { it.licenses.takeIf(List<*>::isNotEmpty) } ?: emptyList()),
            )
        }
        JsonOutput.toJson(facts)
    }
}

/**
 * A licence the page knows, and the words POMs name it by. The page carries the text of one with
 * [text]; one without, a vendor's terms of service that change with time, is linked to at [url].
 */
private class KnownLicence(val id: String, val title: String, val matches: Regex, val text: Boolean = true, val url: String? = null)

private val knownLicences = listOf(
    KnownLicence("Apache-2.0", "Apache License 2.0", Regex("apache[^,]*2(\\.0)?|apache\\.org/licenses/license-2\\.0|^apache-2\\.0$", RegexOption.IGNORE_CASE)),
    KnownLicence("MIT", "MIT License", Regex("^mit( license)?$|opensource\\.org/licenses/mit", RegexOption.IGNORE_CASE)),
    KnownLicence("BSD-3-Clause", "BSD 3-Clause License", Regex("bsd[- ]3|3-clause bsd|new bsd|opensource\\.org/licenses/bsd-3-clause", RegexOption.IGNORE_CASE)),
    KnownLicence("BSD-2-Clause", "BSD 2-Clause License", Regex("bsd[- ]2|2-clause bsd|simplified bsd|opensource\\.org/licenses/bsd-2-clause", RegexOption.IGNORE_CASE)),
    KnownLicence(
        "Android-SDK", "Android Software Development Kit License", Regex("android software development kit|developer\\.android\\.com/studio/terms", RegexOption.IGNORE_CASE),
        text = false, url = "https://developer.android.com/studio/terms",
    ),
    KnownLicence(
        "ML-Kit", "ML Kit Terms of Service", Regex("ml kit terms|developers\\.google\\.com/ml-kit/terms", RegexOption.IGNORE_CASE),
        text = false, url = "https://developers.google.com/ml-kit/terms",
    ),
)

/** The known licence a POM's or the manifest's words name, if any; [name] first, then [url]. */
private fun knownLicence(name: String?, url: String?): KnownLicence? =
    knownLicences.firstOrNull { known -> name != null && known.matches.containsMatchIn(name) }
        ?: knownLicences.firstOrNull { known -> known.id.equals(name, ignoreCase = true) }
        ?: knownLicences.firstOrNull { known -> url != null && known.matches.containsMatchIn(url) }

/** Licence and notice files: a library's own and the third parties' it ships. */
private val noticeName = Regex("(?i)^(license|licence|notice|third_party_notices?|copying)([-_][^./]*)?(\\.txt|\\.md)?$")

/**
 * Writes `licenses/index.json` and the licence texts it points to into [outputDirectory], to be
 * merged into the app's assets.
 */
@CacheableTask
abstract class OpenSourceLicensesTask : DefaultTask() {
    /** From [pomFacts]. */
    @get:Input
    abstract val poms: Property<String>

    /** The id (group:artifact:version) of each of [artifactPaths], in the same order. */
    @get:Input
    abstract val artifactIds: ListProperty<String>

    /** The archives of the modules, one for each of [artifactIds]; a file may serve more than one. */
    @get:Internal
    abstract val artifactPaths: ListProperty<String>

    /** The same archives as [artifactPaths], for Gradle to see when they change. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifactFiles: ConfigurableFileCollection

    /** The texts of [knownLicences], one `<id>.txt` each. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licenceTexts: DirectoryProperty

    /** The components bundled as assets, each with its licence file. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val bundled: RegularFileProperty

    /** The app's source assets, where the bundled components' licence files lie. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val assets: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun write() {
        val out = outputDirectory.get().asFile.resolve("licenses")
        out.deleteRecursively()
        out.resolve("texts").mkdirs()
        // Texts are stored once, however many components share them.
        val stored = LinkedHashMap<String, String>()
        fun store(text: String): String {
            val normal = text.replace("\r\n", "\n").trim() + "\n"
            val hash = MessageDigest.getInstance("SHA-256").digest(normal.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
            return stored.getOrPut(hash) {
                val name = "texts/$hash.txt"
                out.resolve(name).writeText(normal)
                name
            }
        }
        val licenceDir = licenceTexts.get().asFile
        fun licenceText(known: KnownLicence): String {
            val file = licenceDir.resolve("${known.id}.txt")
            if (!file.isFile) throw GradleException("No text for the ${known.title}: add ${file.path}")
            return store(file.readText())
        }

        val ids = artifactIds.get()
        val files = artifactPaths.get().map(::File)
        if (ids.size != files.size) throw GradleException("Licences: ${ids.size} ids for ${files.size} artifacts")
        val noticesById = HashMap<String, MutableList<String>>()
        ids.zip(files).forEach { (id, file) -> noticesById.getOrPut(id) { ArrayList() } += notices(file).map(::store) }

        val components = ArrayList<Map<String, Any?>>()
        val unknown = ArrayList<String>()
        @Suppress("UNCHECKED_CAST")
        for (fact in JsonSlurper().parseText(poms.get()) as List<Map<String, Any?>>) {
            val id = fact["id"] as String
            val parts = id.split(':')
            val licences = (fact["licenses"] as List<Map<String, String?>>)
            val titles = ArrayList<Map<String, String?>>()
            val texts = ArrayList<String>()
            for (licence in licences) {
                val known = knownLicence(licence["name"], licence["url"])
                if (known == null) {
                    unknown += "$id: ${licence["name"]} <${licence["url"]}>"
                    continue
                }
                titles += mapOf("name" to known.title, "url" to (known.url ?: licence["url"]))
                if (known.text) texts += licenceText(known)
            }
            if (licences.isEmpty()) unknown += "$id: its POM names no licence"
            // A module's own licence text, kept in app/licenses/modules/, says who holds its copyright
            // where a licence template cannot, and takes the template's place.
            val own = licenceDir.resolve("modules/${parts[0]}_${parts[1]}.txt")
            if (own.isFile) {
                texts.clear()
                texts += store(own.readText())
            }
            // A library's own notice files say who holds its copyright, which a licence's text does not.
            texts += noticesById[id].orEmpty()
            components += mapOf(
                "name" to ((fact["name"] as String?) ?: parts[1]),
                "coordinates" to "${parts[0]}:${parts[1]}",
                "version" to parts.getOrNull(2),
                "url" to fact["url"],
                "organization" to fact["organization"],
                "licenses" to titles.distinct(),
                "texts" to texts.distinct(),
            )
        }

        val assetsDir = assets.get().asFile
        val listed = HashSet<String>()
        @Suppress("UNCHECKED_CAST")
        for (entry in JsonSlurper().parse(bundled.get().asFile) as List<Map<String, Any?>>) {
            val name = entry["name"] as String
            val licenceName = entry["license"] as String
            val known = knownLicence(licenceName, null)
            val paths = (entry["files"] as List<String>)
            val texts = paths.map { path ->
                val file = assetsDir.resolve(path)
                if (!file.isFile) throw GradleException("bundled-components.json: $name's $path is not in the assets")
                listed += path
                store(file.readText())
            } + (entry["bundledNotices"] as List<String>?).orEmpty().mapNotNull { path ->
                // What a bundler kept of the licence comments of the packages it folded in, as esbuild writes it.
                val file = assetsDir.resolve(path)
                if (!file.isFile) throw GradleException("bundled-components.json: $name's $path is not in the assets")
                val script = file.readText()
                val start = script.indexOf("Bundled license information:")
                if (start < 0) throw GradleException("bundled-components.json: $path holds no bundled licence information")
                val end = script.indexOf("*/", start).takeIf { it > 0 } ?: script.length
                store(script.substring(start, end))
            }
            components += mapOf(
                "name" to name,
                "coordinates" to null,
                "version" to entry["version"],
                "url" to entry["url"],
                "organization" to entry["organization"],
                "licenses" to listOf(mapOf("name" to (known?.title ?: licenceName), "url" to known?.url)),
                "texts" to texts,
            )
        }
        // A licence file in the assets that the manifest does not name is a component the page would leave out.
        val unlisted = assetsDir.walkTopDown()
            .filter { it.isFile && !it.name.startsWith("._") && noticeName.matches(it.name) }
            .map { it.relativeTo(assetsDir).invariantSeparatorsPath }
            .filter { it !in listed }
            .toList()
        if (unlisted.isNotEmpty()) {
            throw GradleException("Name these bundled licence files in app/licenses/bundled-components.json: ${unlisted.joinToString()}")
        }
        if (unknown.isNotEmpty()) {
            throw GradleException(
                "The open-source licences page knows no text for these licences. Add the licence to knownLicences in " +
                    "buildSrc/src/main/kotlin/OpenSourceLicenses.kt and its text to app/licenses/:\n" + unknown.joinToString("\n"),
            )
        }
        components.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it["name"] as String })
        out.resolve("index.json").writeText(JsonOutput.toJson(mapOf("components" to components)))
    }

    /**
     * The licence and notice files [archive] carries, at its root, in META-INF, and in an AAR's
     * classes.jar. Google Play services' third_party_licenses.txt, one long file of every library
     * it was built from, is cut where its third_party_licenses.json says, one notice per library,
     * so that what several of its modules share is stored once.
     */
    private fun notices(archive: File): List<String> {
        if (!archive.isFile || archive.extension !in setOf("aar", "jar")) return emptyList()
        val found = ArrayList<String>()
        var playIndex: ByteArray? = null
        var playTexts: ByteArray? = null
        fun scan(stream: ZipInputStream) {
            while (true) {
                val entry = stream.nextEntry ?: break
                val path = entry.name
                val name = path.substringAfterLast('/')
                val parent = path.substringBeforeLast('/', "")
                when {
                    entry.isDirectory -> Unit
                    path == "classes.jar" -> scan(ZipInputStream(stream.readBytes().inputStream()))
                    path == "third_party_licenses.json" -> playIndex = stream.readBytes()
                    path == "third_party_licenses.txt" -> playTexts = stream.readBytes()
                    (parent.isEmpty() || parent == "META-INF") && noticeName.matches(name) -> found += stream.readBytes().decodeToString()
                }
            }
        }
        ZipInputStream(archive.inputStream().buffered()).use(::scan)
        val index = playIndex
        val texts = playTexts
        if (index != null && texts != null) {
            @Suppress("UNCHECKED_CAST")
            val pieces = JsonSlurper().parse(index) as Map<String, Map<String, Number>>
            for ((library, at) in pieces.entries.sortedBy { it.key.lowercase() }) {
                val start = at.getValue("start").toInt()
                val end = (start + at.getValue("length").toInt()).coerceAtMost(texts.size)
                if (start in 0 until end) found += "$library:\n\n" + texts.copyOfRange(start, end).decodeToString().trim()
            }
        } else if (texts != null) {
            found += texts.decodeToString()
        }
        return found.filter { it.isNotBlank() }
    }
}
