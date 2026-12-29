package com.downloadmaster.core.engine.media

import com.downloadmaster.core.common.MediaBlock
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import okhttp3.HttpUrl
import org.w3c.dom.Element

internal data class DashTrack(
    val id: String,
    val isAudio: Boolean,
    val mimeType: String,
    val bandwidth: Long,
    val width: Int?,
    val height: Int?,
    val codecs: String?,
    val language: String?,
    val plan: TrackPlan,
)

internal data class DashManifest(val tracks: List<DashTrack>, val seconds: Double)

/** Static, single-period MPDs. Any ContentProtection means DRM and is refused. */
internal object DashParser {
    private val duration = Regex("""P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?)?""")
    private val variable = Regex("""\$(RepresentationID|Number|Bandwidth|Time)?(?:%0(\d+)d)?\$""")

    fun parse(text: String, base: HttpUrl): DashManifest {
        // A DTD is never part of an MPD and would allow entity attacks.
        if ("<!DOCTYPE" in text) throw StreamBlocked(MediaBlock.UNSUPPORTED, "Invalid manifest")
        val root = try {
            DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(ByteArrayInputStream(text.toByteArray())).documentElement
        } catch (error: Exception) {
            throw StreamBlocked(MediaBlock.UNSUPPORTED, "The manifest is not valid XML")
        }
        if (root.getAttribute("type") == "dynamic") {
            throw StreamBlocked(MediaBlock.LIVE, "Live streams are not supported")
        }
        val all = root.getElementsByTagName("*")
        for (i in 0 until all.length) {
            if ((all.item(i) as Element).tagName.substringAfter(':') == "ContentProtection") {
                throw StreamBlocked(MediaBlock.PROTECTED, "The content is protected by DRM")
            }
        }
        val periods = root.children("Period")
        if (periods.size != 1) {
            throw StreamBlocked(MediaBlock.UNSUPPORTED, "Manifests with several periods are not supported")
        }
        val period = periods.single()
        val seconds = seconds(period.getAttribute("duration")) ?: seconds(root.getAttribute("mediaPresentationDuration")) ?: 0.0
        val periodBase = period.base(root.base(base))

        val tracks = period.children("AdaptationSet").flatMap { set ->
            val setBase = set.base(periodBase)
            set.children("Representation").mapNotNull { representation ->
                fun value(name: String) = representation.getAttribute(name).ifEmpty { set.getAttribute(name) }
                val mime = value("mimeType")
                val kind = set.getAttribute("contentType").ifEmpty { mime.substringBefore('/') }
                if (kind != "video" && kind != "audio") return@mapNotNull null
                val id = representation.getAttribute("id")
                val bandwidth = representation.getAttribute("bandwidth").toLongOrNull() ?: 0
                val levels = listOf(period, set, representation)
                DashTrack(
                    id, kind == "audio", mime.ifEmpty { "$kind/mp4" }, bandwidth,
                    value("width").toIntOrNull(), value("height").toIntOrNull(),
                    value("codecs").ifEmpty { null }, set.getAttribute("lang").ifEmpty { null },
                    plan(levels, representation.base(setBase), id, bandwidth, seconds),
                )
            }
        }
        if (tracks.isEmpty()) throw StreamBlocked(MediaBlock.UNSUPPORTED, "No audio or video tracks")
        return DashManifest(tracks, seconds)
    }

    private fun plan(levels: List<Element>, base: HttpUrl, id: String, bandwidth: Long, seconds: Double): TrackPlan {
        val templates = levels.flatMap { it.children("SegmentTemplate") }
        if (templates.isNotEmpty()) return fromTemplate(templates, base, id, bandwidth, seconds)
        val list = levels.flatMap { it.children("SegmentList") }.lastOrNull()
        if (list != null) {
            fun piece(element: Element, url: String, range: String) = StreamPiece(
                element.getAttribute(url).let { if (it.isEmpty()) base.toString() else resolve(base, it) },
                element.getAttribute(range).ifEmpty { null }?.let {
                    it.substringBefore('-').toLong()..it.substringAfter('-').toLong()
                },
            )
            return TrackPlan(
                list.children("Initialization").firstOrNull()?.let { piece(it, "sourceURL", "range") },
                list.children("SegmentURL").map { piece(it, "media", "mediaRange") },
            )
        }
        // SegmentBase or nothing: the representation is one complete file.
        return TrackPlan(null, emptyList(), singleFile = base.toString())
    }

    private fun fromTemplate(
        templates: List<Element>,
        base: HttpUrl,
        id: String,
        bandwidth: Long,
        periodSeconds: Double,
    ): TrackPlan {
        // Deeper levels override attributes of outer ones.
        fun value(name: String) = templates.lastOrNull { it.hasAttribute(name) }?.getAttribute(name)
        fun fill(pattern: String, number: Long, time: Long): String = variable.replace(pattern) { match ->
            val text = when (match.groupValues[1]) {
                "RepresentationID" -> id
                "Number" -> number.toString()
                "Bandwidth" -> bandwidth.toString()
                "Time" -> time.toString()
                else -> "$"
            }
            val width = match.groupValues[2].toIntOrNull() ?: 0
            text.padStart(width, '0')
        }

        val media = value("media") ?: throw StreamBlocked(MediaBlock.UNSUPPORTED, "Segment template without media")
        val timescale = value("timescale")?.toLongOrNull() ?: 1
        val first = value("startNumber")?.toLongOrNull() ?: 1
        val periodEnd = (periodSeconds * timescale).toLong() + (value("presentationTimeOffset")?.toLongOrNull() ?: 0)
        val pieces = mutableListOf<StreamPiece>()
        fun add(number: Long, time: Long) {
            if (pieces.size >= MAX_PIECES) throw StreamBlocked(MediaBlock.UNSUPPORTED, "Too many segments")
            pieces += StreamPiece(resolve(base, fill(media, number, time)))
        }

        val timeline = templates.flatMap { it.children("SegmentTimeline") }.lastOrNull()
        if (timeline != null) {
            val entries = timeline.children("S")
            var time = 0L
            var number = first
            entries.forEachIndexed { index, entry ->
                entry.getAttribute("t").toLongOrNull()?.let { time = it }
                val length = entry.getAttribute("d").toLong()
                var repeat = entry.getAttribute("r").toLongOrNull() ?: 0
                if (repeat < 0) {
                    val end = entries.getOrNull(index + 1)?.getAttribute("t")?.toLongOrNull() ?: periodEnd
                    repeat = (end - time + length - 1) / length - 1
                }
                for (i in 0..repeat) {
                    add(number++, time)
                    time += length
                }
            }
        } else {
            val length = value("duration")?.toLongOrNull()
                ?: throw StreamBlocked(MediaBlock.UNSUPPORTED, "Segment template without timing")
            val count = Math.ceil(periodSeconds * timescale / length - 0.001).toLong()
            for (i in 0 until count) add(first + i, i * length)
        }
        val init = value("initialization")?.let { StreamPiece(resolve(base, fill(it, first, 0))) }
        return TrackPlan(init, pieces)
    }

    private fun resolve(base: HttpUrl, uri: String): String = base.resolve(uri)?.toString()
        ?: throw StreamBlocked(MediaBlock.UNSUPPORTED, "Unsupported segment address")

    private fun seconds(value: String): Double? {
        val match = duration.matchEntire(value) ?: return null
        val (days, hours, minutes, rest) = match.destructured
        return (days.toDoubleOrNull() ?: 0.0) * 86_400 + (hours.toDoubleOrNull() ?: 0.0) * 3_600 +
            (minutes.toDoubleOrNull() ?: 0.0) * 60 + (rest.toDoubleOrNull() ?: 0.0)
    }

    private fun Element.children(name: String): List<Element> = buildList {
        var node = firstChild
        while (node != null) {
            if (node is Element && node.tagName.substringAfter(':') == name) add(node)
            node = node.nextSibling
        }
    }

    private fun Element.base(parent: HttpUrl): HttpUrl =
        children("BaseURL").firstOrNull()?.textContent?.trim()?.let { parent.resolve(it) } ?: parent
}
