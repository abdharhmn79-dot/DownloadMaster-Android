package com.downloadmaster.core.engine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals

/** Test media generated locally with ffmpeg: synthetic pictures and tones, free of rights. */
object Fixtures {
    val available: Boolean by lazy {
        runCatching { run(listOf("ffmpeg", "-version")) }.isSuccess &&
            runCatching { run(listOf("ffprobe", "-version")) }.isSuccess
    }

    private val root: File by lazy {
        Files.createTempDirectory("media").toFile().also { folder ->
            Runtime.getRuntime().addShutdownHook(Thread { folder.deleteRecursively() })
        }
    }
    private val made = HashMap<String, File>()

    private fun run(command: List<String>, directory: File? = null): String {
        val log = Files.createTempFile("cmd", ".log").toFile()
        val exit = ProcessBuilder(command).directory(directory).redirectErrorStream(true)
            .redirectOutput(log).start().waitFor()
        val text = log.readText().also { log.delete() }
        check(exit == 0) { "${command.joinToString(" ")}\n$text" }
        return text
    }

    private const val SOURCE =
        "-f lavfi -i testsrc2=s=640x360:r=25:d=6 -f lavfi -i sine=f=440:d=6 -shortest"
    private const val H264 = "-c:v libx264 -preset ultrafast -g 25 -keyint_min 25 -sc_threshold 0 -pix_fmt yuv420p"
    private const val LADDER =
        "-filter_complex [0:v]split=2[hi][x];[x]scale=320:180[lo] -map [hi] -map [lo] -map 1:a $H264 -b:v:0 700k -b:v:1 200k -c:a aac -b:a 96k"
    private const val HLS = "-f hls -hls_time 1 -hls_playlist_type vod -master_pl_name master.m3u8"

    @Synchronized
    fun folder(name: String): File = made.getOrPut(name) {
        val folder = File(root, name).apply { mkdirs() }
        fun ffmpeg(arguments: String) = run(
            listOf("ffmpeg", "-hide_banner", "-loglevel", "error", "-y") +
                // "-option|a|b" stands for one option whose value contains spaces.
                arguments.split(' ').filter { it.isNotEmpty() }.flatMap { argument ->
                    if ('|' in argument) {
                        listOf(argument.substringBefore('|'), argument.substringAfter('|').replace('|', ' '))
                    } else {
                        listOf(argument)
                    }
                },
            folder,
        )
        when (name) {
            "hls-ts" -> ffmpeg(
                "$SOURCE -filter_complex [0:v]split=2[hi][x];[x]scale=320:180[lo] -map [hi] -map 1:a -map [lo] " +
                    "-map 1:a $H264 -b:v:0 700k -b:v:1 200k -c:a aac $HLS -hls_segment_filename s%v_%03d.ts " +
                    "-var_stream_map|v:0,a:0|v:1,a:1 v%v.m3u8",
            )
            "hls-fmp4" -> ffmpeg(
                "$SOURCE $LADDER $HLS -hls_segment_type fmp4 -hls_segment_filename s%v_%03d.m4s " +
                    "-var_stream_map|v:0,agroup:a|v:1,agroup:a|a:0,agroup:a,default:yes v%v.m3u8",
            )
            "hls-ts-split" -> ffmpeg(
                "$SOURCE $LADDER $HLS -hls_segment_filename s%v_%03d.ts " +
                    "-var_stream_map|v:0,agroup:a|v:1,agroup:a|a:0,agroup:a,default:yes v%v.m3u8",
            )
            "hls-range" -> ffmpeg("$SOURCE $H264 -c:a aac -f hls -hls_time 1 -hls_playlist_type vod -hls_flags single_file index.m3u8")
            "hls-aes" -> {
                File(folder, "key.bin").writeBytes(ByteArray(16) { it.toByte() })
                File(folder, "key.info").writeText("key.bin\nkey.bin\n")
                ffmpeg("$SOURCE $H264 -c:a aac -f hls -hls_time 1 -hls_playlist_type vod -hls_key_info_file key.info index.m3u8")
            }
            "dash" -> ffmpeg("$SOURCE $LADDER -f dash -seg_duration 1 -adaptation_sets|id=0,streams=v|id=1,streams=a out.mpd")
            "dash-number" -> ffmpeg("$SOURCE $LADDER -f dash -seg_duration 1 -use_timeline 0 -adaptation_sets|id=0,streams=v|id=1,streams=a out.mpd")
            "dash-single" -> ffmpeg("$SOURCE $LADDER -f dash -seg_duration 1 -single_file 1 -adaptation_sets|id=0,streams=v|id=1,streams=a out.mpd")
            "dash-base" -> {
                val fragmented = "-movflags frag_keyframe+empty_moov+default_base_moof"
                ffmpeg("-f lavfi -i testsrc2=s=640x360:r=25:d=6 $H264 -b:v 700k $fragmented v.mp4")
                ffmpeg("-f lavfi -i sine=f=440:d=6 -c:a aac $fragmented -frag_duration 1000000 a.mp4")
                fun set(type: String, file: String, extra: String) =
                    "<AdaptationSet contentType=\"$type\"><Representation id=\"$type\" mimeType=\"$type/mp4\" " +
                        "bandwidth=\"100000\" $extra><BaseURL>$file</BaseURL><SegmentBase/></Representation></AdaptationSet>"
                File(folder, "out.mpd").writeText(
                    "<?xml version=\"1.0\"?><MPD type=\"static\" mediaPresentationDuration=\"PT6S\"><Period>" +
                        set("video", "v.mp4", "width=\"640\" height=\"360\"") + set("audio", "a.mp4", "") +
                        "</Period></MPD>",
                )
            }
            "dash-webm" -> ffmpeg(
                "$SOURCE -map 0:v -map 1:a -c:v libvpx-vp9 -deadline realtime -cpu-used 8 -g 25 -b:v 200k -c:a libopus " +
                    "-f dash -seg_duration 1 -dash_segment_type webm out.mpd",
            )
            "files" -> {
                ffmpeg("$SOURCE $H264 -c:a aac clip.mp4")
                ffmpeg("$SOURCE $H264 -c:a aac clip.mkv")
                ffmpeg("$SOURCE -c:v libvpx-vp9 -deadline realtime -cpu-used 8 -c:a libopus clip.webm")
                listOf("tone.mp3", "tone.m4a", "tone.aac", "tone.wav").forEach { ffmpeg("-f lavfi -i sine=f=440:d=6 $it") }
            }
        }
        folder
    }

    /** Fails on any decoding error and returns "type:codec:height" for each stream. */
    fun inspect(file: File): List<String> {
        val errors = run(listOf("ffmpeg", "-hide_banner", "-v", "error", "-i", file.path, "-map", "0", "-f", "null", "-"))
        assertEquals("decode errors in ${file.name}", "", errors.trim())
        return run(
            listOf("ffprobe", "-v", "error", "-show_entries", "stream=codec_type,codec_name,height", "-of", "csv=p=0", file.path),
        ).lines().filter { it.count { c -> c == ',' } >= 1 }.map { line ->
            val fields = line.split(',')
            "${fields[1]}:${fields[0]}:${fields.getOrElse(2) { "" }}"
        }.distinct().sorted()
    }

    fun videoFrames(file: File): Int = run(
        listOf(
            "ffprobe", "-v", "error", "-select_streams", "v:0", "-count_frames",
            "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", file.path,
        ),
    ).trim().lines().first().trim(',').toInt()

    fun seconds(file: File): Double = run(
        listOf("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", file.path),
    ).trim().toDouble()
}
