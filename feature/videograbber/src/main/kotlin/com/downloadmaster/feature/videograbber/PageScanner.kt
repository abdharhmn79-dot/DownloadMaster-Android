package com.downloadmaster.feature.videograbber

data class ScannedMedia(val url: String, val type: MediaType?)

data class PageScan(val title: String, val posterUrl: String?, val media: List<ScannedMedia>)

/**
 * Reads media elements, their sources, media links and social tags from the page and
 * from same-origin iframes. Cross-origin iframes cannot be read by script; their
 * requests are still seen by the WebView.
 */
object PageScanner {
    val SCRIPT = """
        (function () {
          var found = [], posters = [];
          function absolute(doc, value) {
            try { return new URL(value, doc.baseURI).href; } catch (e) { return ''; }
          }
          function add(doc, kind, value) {
            if (!value) return;
            var url = absolute(doc, value);
            if (/^https?:/i.test(url)) found.push(kind + '\t' + url);
          }
          function scan(doc, depth) {
            doc.querySelectorAll('video, audio').forEach(function (element) {
              var kind = element.tagName.toLowerCase();
              add(doc, kind, element.currentSrc);
              add(doc, kind, element.getAttribute('src'));
              if (element.getAttribute('poster')) posters.push(absolute(doc, element.getAttribute('poster')));
              element.querySelectorAll('source').forEach(function (source) {
                add(doc, kind, source.getAttribute('src'));
              });
            });
            doc.querySelectorAll('a[href]').forEach(function (link) {
              var value = link.getAttribute('href');
              if (/\.(mp4|webm|mkv|mp3|m4a|aac|wav|m3u8|mpd)([?#]|$)/i.test(value)) add(doc, 'link', value);
            });
            doc.querySelectorAll('meta[property^="og:video"], meta[property^="og:audio"]').forEach(function (meta) {
              var property = meta.getAttribute('property');
              var value = meta.getAttribute('content');
              if (/(video|audio)(:url|:secure_url)?$/.test(property) && /\.(mp4|webm|mp3|m4a|m3u8|mpd)([?#]|$)/i.test(value)) {
                add(doc, 'link', value);
              }
            });
            var image = doc.querySelector('meta[property="og:image"]');
            if (image) posters.push(absolute(doc, image.getAttribute('content')));
            if (depth < 3) {
              doc.querySelectorAll('iframe').forEach(function (frame) {
                try { if (frame.contentDocument) scan(frame.contentDocument, depth + 1); } catch (e) {}
              });
            }
          }
          scan(document, 0);
          var meta = document.querySelector('meta[property="og:title"]');
          var title = (meta && meta.getAttribute('content')) || document.title || '';
          return ['title\t' + title.replace(/\s+/g, ' ')]
            .concat(posters.slice(0, 1).map(function (p) { return 'poster\t' + p; }), found)
            .join('\n');
        })()
    """.trimIndent()

    /** evaluateJavascript hands back the returned string as a JSON string literal. */
    fun parse(result: String?): PageScan? {
        val text = unquote(result ?: return null) ?: return null
        var title = ""
        var poster: String? = null
        val media = mutableListOf<ScannedMedia>()
        text.split('\n').forEach { line ->
            val kind = line.substringBefore('\t')
            val value = line.substringAfter('\t', "")
            when {
                value.isEmpty() -> Unit
                kind == "title" -> title = value
                kind == "poster" -> poster = value
                kind == "video" -> media += ScannedMedia(value, MediaType.VIDEO)
                kind == "audio" -> media += ScannedMedia(value, MediaType.AUDIO)
                kind == "link" -> media += ScannedMedia(value, null)
            }
        }
        return PageScan(title, poster, media.distinctBy { it.url })
    }

    private fun unquote(literal: String): String? {
        if (literal.length < 2 || !literal.startsWith('"') || !literal.endsWith('"')) return null
        val out = StringBuilder()
        var i = 1
        while (i < literal.length - 1) {
            val c = literal[i++]
            if (c != '\\' || i >= literal.length - 1) {
                out.append(c)
                continue
            }
            when (val escaped = literal[i++]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> {
                    val code = literal.substring(i, minOf(i + 4, literal.length - 1)).toIntOrNull(16) ?: return null
                    out.append(code.toChar())
                    i += 4
                }
                else -> out.append(escaped)
            }
        }
        return out.toString()
    }
}
